#!/usr/bin/env python3
"""Loads monitoring/grafana/ddk-overview.json into a real Grafana and runs the query of every panel.

Needs Docker. Starts a page with sample metrics, a Prometheus that scrapes it and a Grafana that is provisioned
with the dashboard, on a network of their own. Fails when Grafana does not load the dashboard, when a query is
rejected, when it returns nothing, or when the result lacks a label that the query groups by. That the
application registers these metrics is checked by MonitoringMetricsTest in ddk-example-inventory.
"""

import json
import re
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.request
from pathlib import Path

PROMETHEUS = "prom/prometheus:v3.5.0"
GRAFANA = "grafana/grafana:12.4.0"
WEB = "busybox:1.37"
DASHBOARD = Path(__file__).resolve().parent.parent / "monitoring" / "grafana" / "ddk-overview.json"
NAME = "ddk-dashboard-check"

SAMPLES = """\
ddk_projection_pending{projection="order-summary"} 3
ddk_projection_failing{projection="order-summary"} 1
ddk_projection_oldest_age_seconds{projection="order-summary"} 12
ddk_projection_refresh_seconds_count{projection="order-summary",outcome="success"} 40
ddk_projection_refresh_seconds_sum{projection="order-summary",outcome="success"} 2
ddk_event_publications{status="failed"} 2
ddk_event_publications_sample_age_seconds 30
ddk_event_consume_failures{group="inventory"} 4
ddk_event_publish_seconds_count{messaging_destination_name="order-events",error="none"} 25
ddk_event_consume_seconds_count{messaging_consumer_group_name="inventory",error="none"} 25
ddk_cache_access_total{cache="product",result="local_hit"} 90
ddk_cache_access_total{cache="product",result="miss"} 10
ddk_cache_remote_errors_total{cache="product",operation="get"} 1
"""

PROMETHEUS_CONFIG = """\
global:
  scrape_interval: 1s
scrape_configs:
  - job_name: shop
    metrics_path: /metrics.txt
    fallback_scrape_protocol: PrometheusText0.0.4
    static_configs:
      - targets: ["metrics:8000"]
"""

DATASOURCE = """\
apiVersion: 1
datasources:
  - {name: Prometheus, uid: prometheus, type: prometheus, access: proxy, url: "http://prometheus:9090", jsonData: {timeInterval: 1s}}
"""

PROVIDER = """\
apiVersion: 1
providers:
  - {name: ddk, type: file, options: {path: /dashboards}}
"""


def docker(*arguments, check=True):
    return subprocess.run(["docker", *arguments], check=check, capture_output=True, text=True).stdout.strip()


def clean_up():
    for container in ("metrics", "prometheus", "grafana"):
        docker("rm", "-f", f"{NAME}-{container}", check=False)
    docker("network", "rm", NAME, check=False)


def start(name, image, *options, command=()):
    docker("run", "-d", "--name", f"{NAME}-{name}", "--network", NAME, "--network-alias", name, *options, image, *command)


def call(base, path, body=None):
    request = urllib.request.Request(base + path, data=None if body is None else json.dumps(body).encode(),
                                     headers={"Content-Type": "application/json"})
    with urllib.request.urlopen(request, timeout=10) as response:
        return json.load(response)


def wait_for(description, attempt, seconds=60):
    deadline = time.monotonic() + seconds
    while True:
        try:
            result = attempt()
            if result:
                return result
            problem = "no result"
        except (urllib.error.URLError, OSError, ValueError) as e:
            problem = e
        if time.monotonic() > deadline:
            sys.exit(f"{description}: {problem}\n{docker('logs', '--tail', '30', NAME + '-grafana', check=False)}")
        time.sleep(1)


def run_query(base, expression):
    """Returns (labels of each series, error)."""
    body = {"from": "now-1m", "to": "now", "queries": [{
        "refId": "A", "expr": expression, "range": True, "instant": False, "intervalMs": 1000, "maxDataPoints": 100,
        "datasource": {"type": "prometheus", "uid": "prometheus"}}]}
    try:
        result = call(base, "/api/ds/query", body)["results"]["A"]
    except urllib.error.HTTPError as e:
        return [], e.read().decode()[:300]
    series = [field.get("labels") or {} for frame in result.get("frames", []) for field in frame["schema"]["fields"] if field["type"] == "number"]
    return series, result.get("error")


def main():
    dashboard = json.loads(DASHBOARD.read_text())
    panels = [panel for panel in dashboard["panels"] if panel["type"] != "row"]
    clean_up()
    with tempfile.TemporaryDirectory(dir=Path.cwd()) as directory:
        files = Path(directory)
        files.chmod(0o755)
        for path, text in {"web/metrics.txt": SAMPLES, "prometheus.yml": PROMETHEUS_CONFIG, "datasources/ds.yml": DATASOURCE,
                           "providers/ddk.yml": PROVIDER}.items():
            (files / path).parent.mkdir(exist_ok=True)
            (files / path).write_text(text)
        try:
            docker("network", "create", NAME)
            start("metrics", WEB, "-v", f"{files}/web:/web:ro", command=("httpd", "-f", "-p", "8000", "-h", "/web"))
            start("prometheus", PROMETHEUS, "-v", f"{files}/prometheus.yml:/etc/prometheus/prometheus.yml:ro")
            start("grafana", GRAFANA, "-p", "127.0.0.1::3000", "-e", "GF_AUTH_ANONYMOUS_ENABLED=true", "-e", "GF_AUTH_ANONYMOUS_ORG_ROLE=Admin",
                  "-v", f"{files}/datasources:/etc/grafana/provisioning/datasources:ro",
                  "-v", f"{files}/providers:/etc/grafana/provisioning/dashboards:ro", "-v", f"{DASHBOARD.parent}:/dashboards:ro")
            base = "http://" + docker("port", f"{NAME}-grafana", "3000/tcp").splitlines()[0]
            loaded = wait_for("Grafana did not load the dashboard", lambda: call(base, f"/api/dashboards/uid/{dashboard['uid']}"))["dashboard"]
            if len(loaded["panels"]) != len(dashboard["panels"]):
                sys.exit(f"Grafana loaded {len(loaded['panels'])} of {len(dashboard['panels'])} panels")
            wait_for("Prometheus has no data", lambda: run_query(base, "rate(ddk_cache_access_total[10s])")[0])
            problems = []
            for panel in panels:
                for target in panel["targets"]:
                    series, error = run_query(base, target["expr"].replace("$job", ".*"))
                    wanted = {label.strip() for labels in re.findall(r"\bby \(([^)]*)\)", target["expr"]) for label in labels.split(",")}
                    if error or not series:
                        problems.append(f"{panel['title']}: {error or 'the query returns nothing'}")
                    elif not all(wanted <= set(labels) for labels in series):
                        problems.append(f"{panel['title']}: the result has the labels {series}, the query groups by {sorted(wanted)}")
                    else:
                        print(f"ok   {panel['title']}")
            if problems:
                sys.exit("\n".join(problems))
            print(f"Grafana loaded the dashboard and answered {len(panels)} panels")
        finally:
            clean_up()


if __name__ == "__main__":
    main()
