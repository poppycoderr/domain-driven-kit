#!/usr/bin/env bash
#
# Installs Domain Driven Kit into the local Maven repository and generates projects from its archetypes.
# Releases from 0.10.0 on are on Maven Central, and the script takes them from there. Snapshots and older releases are
# not, so for those it builds the requested ref from source and installs it locally. The same command works for all of them.
#
#   curl -fsSL https://raw.githubusercontent.com/poppycoderr/domain-driven-kit/main/scripts/ddk.sh | bash -s -- new order-service
#
set -euo pipefail

DDK_REPO="${DDK_REPO:-https://github.com/poppycoderr/domain-driven-kit.git}"
DDK_REF="${DDK_REF:-latest}"
DDK_CENTRAL="${DDK_CENTRAL:-https://repo.maven.apache.org/maven2}"
DDK_HOME="${DDK_HOME:-$HOME/.ddk}"
SRC_DIR="$DDK_HOME/src"
# 记录最近一次安装的是哪个 ref、哪个提交、装出来的版本号和 groupId，供下次判断能否直接复用
STATE_FILE="$DDK_HOME/installed"

info() { printf '\033[36m==>\033[0m %s\n' "$*"; }
fail() { printf '\033[31merror:\033[0m %s\n' "$*" >&2; exit 1; }
warn() { printf '\033[33mwarning:\033[0m %s\n' "$*" >&2; }

usage() {
    cat <<'EOF'
Usage: ddk.sh <command> [options]

Commands:
  install                   Put DDK into the local Maven repository: download a release from Maven Central,
                            or build a snapshot or a release before 0.10.0 from source
  new <artifactId>          Generate a project (installs DDK first when needed)
  help                      Show this help

Options for "new":
  --group <groupId>         Project groupId (default: com.example)
  --package <package>       Root package (default: <groupId>.<artifactId without dashes>)
  --layers <3|4>            Three- or four-layer architecture (default: 4)

Environment:
  DDK_REF    What to build: "latest" (default, the newest published release), a tag such as v0.10.0,
             or a branch such as main for the development snapshot
  DDK_REPO   Git repository to clone
  DDK_HOME   Working directory for the source checkout (default: ~/.ddk)
EOF
}

require() {
    command -v "$1" >/dev/null 2>&1 || fail "$1 is required but was not found on PATH"
}

java_version() {
    java -version 2>&1 | awk -F'"' '/version/ {print $2}'
}

check_java() {
    require java
    local version major
    version=$(java_version)
    major=${version%%.*}
    [[ "$major" =~ ^[0-9]+$ && "$major" -ge 21 ]] || fail "JDK 21 or newer is required (found: ${version:-unknown})"
}

# 从 0.10 之后的源码构建 DDK 需要 JDK 21.0.8 起：NullAway 用到的 -XDaddTypeAnnotationsToSymbol 在更早的 21 更新里没有，
# 编译会在 Error Prone 里失败，报错看不出原因。应用本身只需要 Java 21
check_build_java() {
    check_java
    local version major update
    version=$(java_version)
    major=${version%%.*}
    (( major > 21 )) && return
    update=$(echo "$version" | awk -F'[.+_-]' '{print $3}')
    [[ "$update" =~ ^[0-9]+$ && "$update" -ge 8 ]] \
        || fail "Building DDK from source needs JDK 21.0.8 or newer (found: $version). Releases from 0.10.0 on come from Maven Central and need no build"
}

# 0.10.0 起的发布 tag 在中央仓库上
on_central() {
    [[ "$1" =~ ^v([0-9]+)\.([0-9]+)\.([0-9]+)$ ]] || return 1
    (( BASH_REMATCH[1] > 0 || BASH_REMATCH[2] >= 10 ))
}

# 0.10.0 之前的发布 tag，用 JDK 21 的任何更新都能构建
before_central() {
    [[ "$1" =~ ^v0\.[0-9]\.[0-9]+$ ]]
}

ddk_version() {
    mvn -f "$SRC_DIR/pom.xml" -q -N help:evaluate -Dexpression=project.version -DforceStdout
}

# 0.9 及以前是 com.ddk，0.10 起是 com.domaindrivenkit，所以从装好的源码里读，而不是写死
ddk_group() {
    mvn -f "$SRC_DIR/pom.xml" -q -N help:evaluate -Dexpression=project.groupId -DforceStdout
}

# tag 先于中央仓库上的文件公开，这期间最新的 tag 还下载不到。只有明确返回 404 才算没有：
# 连不上中央仓库时（例如 Maven 走公司镜像）不下结论
missing_on_central() {
    local version="${1#v}" status
    command -v curl >/dev/null 2>&1 || return 1
    status=$(curl -sIL -o /dev/null -w '%{http_code}' --max-time 10 \
        "$DDK_CENTRAL/com/domaindrivenkit/ddk-dependencies/$version/ddk-dependencies-$version.pom" 2>/dev/null) || true
    [[ "$status" == "404" ]]
}

# 把 DDK_REF 解析成一个具体的 ref：latest 是最新的、已经能下载的发布 tag。连不上仓库时输出为空
resolve_ref() {
    if [[ "$DDK_REF" != "latest" ]]; then
        echo "$DDK_REF"
        return
    fi
    local tags tag
    tags=$(git ls-remote --tags --refs "$DDK_REPO" 'v*' 2>/dev/null \
        | awk -F/ '{print $3}' | grep -E '^v[0-9]+\.[0-9]+\.[0-9]+$' | sort -rV || true)
    for tag in $tags; do
        if on_central "$tag" && missing_on_central "$tag"; then
            warn "DDK ${tag#v} is not on Maven Central yet; using the release before it"
            continue
        fi
        echo "$tag"
        return
    done
}

# 远端上这个 ref 当前指向的提交。连不上仓库时输出为空
remote_commit() {
    local ref="$1"
    git ls-remote "$DDK_REPO" "refs/tags/$ref^{}" "refs/tags/$ref" "refs/heads/$ref" 2>/dev/null \
        | sort -k2 -r | awk 'NR == 1 {print $1}' || true
}

local_repository() {
    mvn -B -q help:evaluate -Dexpression=settings.localRepository -DforceStdout
}

# 两个 archetype 都已经在本地 Maven 仓库里
artifacts_present() {
    local version="$1" group="$2" repository
    [[ -n "$group" ]] || return 1
    repository=$(local_repository)
    [[ -f "$repository/${group//.//}/ddk-layer3-archetype/$version/ddk-layer3-archetype-$version.jar" \
        && -f "$repository/${group//.//}/ddk-layer4-archetype/$version/ddk-layer4-archetype-$version.jar" ]]
}

install_ddk() {
    require git
    require mvn

    local ref
    ref=$(resolve_ref)
    [[ -n "$ref" ]] || fail "Cannot list the releases of $DDK_REPO. Check the network, or set DDK_REF to a tag or branch"

    if on_central "$ref"; then
        check_java
        local release="${ref#v}" commit layers
        commit=$(remote_commit "$ref")
        info "Downloading DDK $release from Maven Central"
        mkdir -p "$DDK_HOME"
        for layers in 3 4; do
            mvn -B -ntp -q dependency:get -Dartifact="com.domaindrivenkit:ddk-layer${layers}-archetype:$release" -Dtransitive=false
        done
        printf '%s %s %s %s\n' "$ref" "${commit:-unknown}" "$release" "com.domaindrivenkit" > "$STATE_FILE"
        info "DDK $release is ready"
        return
    fi
    if before_central "$ref"; then
        check_java
    else
        check_build_java
    fi

    if [[ -d "$SRC_DIR/.git" ]]; then
        info "Updating DDK source ($ref)"
        git -C "$SRC_DIR" fetch -q --depth 1 origin "$ref"
        git -C "$SRC_DIR" checkout -q --force --detach FETCH_HEAD
    else
        info "Cloning DDK ($ref)"
        mkdir -p "$DDK_HOME"
        git clone -q --depth 1 --branch "$ref" "$DDK_REPO" "$SRC_DIR"
    fi

    # 仓库里始终是 SNAPSHOT 版本，发布版本号只在发布流程中按 tag 改写；按 tag 构建时同样改写，装出来的才是 X.Y.Z
    if [[ "$ref" =~ ^v([0-9]+\.[0-9]+\.[0-9]+)$ ]]; then
        local release="${BASH_REMATCH[1]}"
        mvn -f "$SRC_DIR/pom.xml" -B -ntp -q versions:set -DnewVersion="$release" -DprocessAllModules=true -DgenerateBackupPoms=false
        sed -i.bak "s|<ddk.version>.*</ddk.version>|<ddk.version>$release</ddk.version>|" "$SRC_DIR/ddk-dependencies/pom.xml"
        rm -f "$SRC_DIR/ddk-dependencies/pom.xml.bak"
    fi

    local version commit
    version=$(ddk_version)
    commit=$(git -C "$SRC_DIR" rev-parse HEAD)
    info "Installing DDK $version ($ref, commit ${commit:0:7}) into the local Maven repository"
    mvn -f "$SRC_DIR/pom.xml" -B -ntp -q install \
        -Dmaven.test.skip=true -Djacoco.skip=true -Dspotless.check.skip=true
    printf '%s %s %s %s\n' "$ref" "$commit" "$version" "$(ddk_group)" > "$STATE_FILE"
    info "Installed DDK $version"
}

# 确保 DDK_REF 对应的版本已经装好，并输出要用的版本号。
# 已装的正是这个 ref、远端没有更新、Maven 产物也都在时直接复用；否则重新安装。连不上仓库时只能复用已装的同一个 ref。
ensure_installed() {
    local ref remote installed_ref="" installed_commit="" installed_version="" installed_group=""
    ref=$(resolve_ref)
    if [[ -f "$STATE_FILE" ]]; then
        read -r installed_ref installed_commit installed_version installed_group < "$STATE_FILE" || true
    fi

    if [[ -z "$ref" ]]; then
        [[ -n "$installed_ref" && "$installed_ref" =~ ^v[0-9] ]] \
            || fail "Cannot list the releases of $DDK_REPO, and no release is installed. Check the network, or set DDK_REF"
        warn "Cannot reach $DDK_REPO to look for a newer release; using the installed $installed_ref"
        ref="$installed_ref"
    fi
    remote=$(remote_commit "$ref")

    if [[ "$installed_ref" == "$ref" && -n "$installed_version" ]] && artifacts_present "$installed_version" "$installed_group"; then
        if [[ -z "$remote" ]]; then
            warn "Cannot reach $DDK_REPO to check $ref for changes; using what is installed"
            echo "$installed_version"
            return
        fi
        if [[ "$remote" == "$installed_commit" ]]; then
            echo "$installed_version"
            return
        fi
    fi
    [[ -n "$remote" ]] || fail "Cannot reach $DDK_REPO, and DDK $ref is not installed"

    DDK_REF="$ref" install_ddk >&2
    read -r _ _ installed_version _ < "$STATE_FILE"
    echo "$installed_version"
}

new_project() {
    local artifact_id="${1:-}"
    [[ -n "$artifact_id" && "$artifact_id" != --* ]] || fail "usage: ddk.sh new <artifactId> [--group g] [--package p] [--layers 3|4]"
    shift

    local group_id="com.example" package="" layers="4"
    while [[ $# -gt 0 ]]; do
        case "$1" in
            --group) group_id="${2:?--group needs a value}"; shift 2 ;;
            --package) package="${2:?--package needs a value}"; shift 2 ;;
            --layers) layers="${2:?--layers needs a value}"; shift 2 ;;
            *) fail "unknown option: $1" ;;
        esac
    done
    [[ "$layers" == "3" || "$layers" == "4" ]] || fail "--layers must be 3 or 4"
    [[ -e "$artifact_id" ]] && fail "./$artifact_id already exists"
    [[ -n "$package" ]] || package="$group_id.${artifact_id//-/}"

    require git
    require mvn
    local version
    version=$(ensure_installed)
    local commit ref group
    commit=$(awk '{print $2}' "$STATE_FILE")
    ref=$(awk '{print $1}' "$STATE_FILE")
    group=$(awk '{print $4}' "$STATE_FILE")

    info "Generating $artifact_id ($layers layers, package $package) with DDK $version ($ref, commit ${commit:0:7})"
    mvn -B -ntp -q archetype:generate \
        -DarchetypeGroupId="$group" \
        -DarchetypeArtifactId="ddk-layer${layers}-archetype" \
        -DarchetypeVersion="$version" \
        -DarchetypeCatalog=local \
        -DgroupId="$group_id" \
        -DartifactId="$artifact_id" \
        -Dpackage="$package" \
        -DinteractiveMode=false

    info "Done. Next steps:"
    printf '    cd %s\n    mvn verify\n    mvn spring-boot:run\n' "$artifact_id"
}

case "${1:-help}" in
    install) install_ddk ;;
    new) shift; new_project "$@" ;;
    help | -h | --help) usage ;;
    *) usage; exit 1 ;;
esac
