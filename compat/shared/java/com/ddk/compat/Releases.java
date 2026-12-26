package com.ddk.compat;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;

/**
 * 已发布版本写下的数据，见 {@code compat/README.md}。{@code releases.txt} 从旧到新列出核对过的版本；一个版本写出的内容与前一个相同时不另存，
 * 读到的是离它最近的更早版本的那一份。跨版本测试对每个版本各跑一遍。
 * <p>
 * 构建传入 {@code ddk.compat.baseline}（根 pom 的 {@code api.baseline.version}）时，那个版本必须在清单里：
 * 发布后改了 API 基线却没有核对它写出的数据，测试会失败。
 */
public final class Releases {

    private Releases() {
    }

    public static List<String> versions() {
        List<String> versions = text("releases.txt").lines().filter(line -> !line.isBlank()).toList();
        String baseline = System.getProperty("ddk.compat.baseline");
        if (baseline != null && !baseline.isBlank() && !versions.contains(baseline)) {
            throw new IllegalStateException("The API baseline " + baseline + " is not listed in compat/shared/resources/compat/releases.txt; "
                    + "check what it writes with compat/generator (see compat/README.md)");
        }
        return versions;
    }

    public static String read(String version, String file) {
        List<String> versions = versions();
        return versions.subList(0, versions.indexOf(version) + 1).reversed().stream()
                .map(candidate -> candidate + "/" + file)
                .filter(path -> Releases.class.getResource("/compat/" + path) != null)
                .findFirst()
                .map(Releases::text)
                .orElseThrow(() -> new IllegalStateException("No release up to " + version + " has the fixture " + file));
    }

    private static String text(String path) {
        try (InputStream file = Objects.requireNonNull(Releases.class.getResourceAsStream("/compat/" + path), path)) {
            return new String(file.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
