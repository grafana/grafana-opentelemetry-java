/*
 * Copyright Grafana Labs
 * SPDX-License-Identifier: Apache-2.0
 */

package com.grafana.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import java.util.zip.CRC32;
import org.junit.jupiter.api.Test;

class MicrometerBridgeAgentTest {

  private static final String SKIP_MESSAGE =
      "Grafana OpenTelemetry Java agent: Micrometer OTel bridge detected; skipping agent startup";
  private static final String VERSION_LOG = "Grafana OpenTelemetry Javaagent: version=";
  private static final String PROBE_MAIN = "com.grafana.agent.StartupProbe";
  private static final String PROBE_CLASS_ENTRY = "com/grafana/agent/StartupProbe.class";

  private final Path agentJar = Paths.get(System.getProperty("grafana.javaagent.path"));

  @Test
  void skipsAgentForBridgeNestedInSpringBootExecutableJar() throws Exception {
    Path bootJar = createBootJar(true);

    String output = runProbe(bootJar);

    assertThat(output).contains(SKIP_MESSAGE, "PROBE_APP_MAIN_REACHED");
    assertThat(output).doesNotContain(VERSION_LOG);
  }

  @Test
  void startsAgentForSpringBootExecutableJarWithoutBridge() throws Exception {
    Path bootJar = createBootJar(false);

    String output = runProbe(bootJar);

    assertThat(output).contains(VERSION_LOG, "PROBE_APP_MAIN_REACHED");
    assertThat(output).doesNotContain(SKIP_MESSAGE);
  }

  @Test
  void skipsAgentForBridgeOnOrdinaryClasspath() throws Exception {
    String output = runProbeWithClasspath(System.getProperty("java.class.path"));

    assertThat(output).contains(SKIP_MESSAGE, "PROBE_APP_MAIN_REACHED");
    assertThat(output).doesNotContain(VERSION_LOG);
  }

  @Test
  void skipsAgentForBridgeOnManifestClasspath() throws Exception {
    Path appJar = createManifestClasspathJar();
    Path bridgeJar =
        appJar.resolveSibling(findClasspathJar("micrometer-tracing-bridge-otel-").getFileName());
    try {
      String output = runProbe(appJar);

      assertThat(output).contains(SKIP_MESSAGE, "PROBE_APP_MAIN_REACHED");
      assertThat(output).doesNotContain(VERSION_LOG);
    } finally {
      Files.deleteIfExists(bridgeJar);
      Files.deleteIfExists(appJar.getParent());
    }
  }

  @Test
  void startsAgentForMicrometerMetricsWithoutTracingBridge() throws Exception {
    String output = runProbeWithClasspath(classpathWithoutBridge());

    assertThat(output).contains(VERSION_LOG, "PROBE_APP_MAIN_REACHED");
    assertThat(output).doesNotContain(SKIP_MESSAGE);
  }

  @Test
  void dynamicAttachSkipsWhenBridgeClassIsAlreadyLoaded() throws Exception {
    String output = runDynamicAttachProbe("loaded");

    assertThat(output).contains(SKIP_MESSAGE, "ATTACH_PROBE_MAIN_REACHED");
    assertThat(output).doesNotContain("UPSTREAM_DELEGATED");
  }

  @Test
  void dynamicAttachDelegatesWhenBridgeIsNotPresent() throws Exception {
    String output = runDynamicAttachProbe("delegate");

    assertThat(output).contains("UPSTREAM_DELEGATED", "ATTACH_PROBE_MAIN_REACHED");
    assertThat(output).doesNotContain(SKIP_MESSAGE);
  }

  private String runProbe(Path bootJar) throws Exception {
    return runProbe(new String[] {"-jar", bootJar.toAbsolutePath().toString()}, bootJar);
  }

  private String runProbeWithClasspath(String classpath) throws Exception {
    return runProbe(new String[] {"-cp", classpath, PROBE_MAIN}, null);
  }

  private String runProbe(String[] appArguments, Path fixture) throws Exception {
    return runProbe(appArguments, fixture, true);
  }

  private String runProbeWithoutAgent(String[] appArguments) throws Exception {
    return runProbe(appArguments, null, false);
  }

  private String runProbe(String[] appArguments, Path fixture, boolean attachAgentAtStartup)
      throws Exception {
    Path outputFile = Files.createTempFile("grafana-agent-startup-test", ".log");
    try {
      List<String> command = new ArrayList<>();
      command.add(Paths.get(System.getProperty("java.home"), "bin", "java").toString());
      if (attachAgentAtStartup) {
        command.add("-javaagent:" + agentJar.toAbsolutePath());
      }
      command.add("-Dotel.traces.exporter=none");
      command.add("-Dotel.metrics.exporter=none");
      command.add("-Dotel.logs.exporter=none");
      command.addAll(List.of(appArguments));

      Process process =
          new ProcessBuilder(command)
              .redirectErrorStream(true)
              .redirectOutput(outputFile.toFile())
              .start();
      if (!process.waitFor(30, java.util.concurrent.TimeUnit.SECONDS)) {
        process.destroyForcibly();
        throw new AssertionError("Agent startup probe did not exit within 30 seconds");
      }
      String output = Files.readString(outputFile);
      assertThat(process.exitValue()).withFailMessage(output).isZero();
      return output;
    } finally {
      Files.deleteIfExists(outputFile);
      if (fixture != null) {
        Files.deleteIfExists(fixture);
      }
    }
  }

  private Path createBootJar(boolean includeBridge) throws IOException {
    Path bootJar = Files.createTempFile("micrometer-bridge-boot-fixture", ".jar");
    Manifest manifest = new Manifest();
    manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
    manifest
        .getMainAttributes()
        .putValue("Main-Class", "org.springframework.boot.loader.launch.JarLauncher");
    manifest.getMainAttributes().putValue("Start-Class", PROBE_MAIN);

    try (JarOutputStream output = new JarOutputStream(Files.newOutputStream(bootJar), manifest)) {
      addBootLoader(output);
      output.putNextEntry(new JarEntry("BOOT-INF/classes/"));
      output.closeEntry();
      addBytes(output, "BOOT-INF/classes/" + PROBE_CLASS_ENTRY, readProbeClass());
      output.putNextEntry(new JarEntry("BOOT-INF/lib/"));
      output.closeEntry();
      Path micrometerCore = findClasspathJar("micrometer-core-");
      // Check that an artifact-name match alone does not suppress agent startup.
      addNestedJar(
          output,
          micrometerCore,
          includeBridge
              ? micrometerCore.getFileName().toString()
              : "micrometer-tracing-bridge-otel-unrelated.jar");
      if (includeBridge) {
        Path bridge = findClasspathJar("micrometer-tracing-bridge-otel-");
        addNestedJar(output, bridge, bridge.getFileName().toString());
      }
    }
    return bootJar;
  }

  private Path createManifestClasspathJar() throws IOException {
    Path directory = Files.createTempDirectory("micrometer-manifest-classpath-fixture");
    Path bridgeJar = findClasspathJar("micrometer-tracing-bridge-otel-");
    Files.copy(bridgeJar, directory.resolve(bridgeJar.getFileName()));

    Manifest manifest = new Manifest();
    manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
    manifest.getMainAttributes().putValue("Main-Class", PROBE_MAIN);
    manifest.getMainAttributes().putValue("Class-Path", bridgeJar.getFileName().toString());
    Path appJar = directory.resolve("manifest-classpath-app.jar");
    try (JarOutputStream output = new JarOutputStream(Files.newOutputStream(appJar), manifest)) {
      addBytes(output, PROBE_CLASS_ENTRY, readProbeClass());
    }
    return appJar;
  }

  private static void addNestedJar(JarOutputStream output, Path jar, String entryName)
      throws IOException {
    addStoredBytes(output, "BOOT-INF/lib/" + entryName, Files.readAllBytes(jar));
  }

  private static String classpathWithoutBridge() {
    List<String> entries = new ArrayList<>();
    for (String entry :
        System.getProperty("java.class.path")
            .split(java.util.regex.Pattern.quote(java.io.File.pathSeparator))) {
      if (!Paths.get(entry)
          .getFileName()
          .toString()
          .startsWith("micrometer-tracing-bridge-otel-")) {
        entries.add(entry);
      }
    }
    return String.join(java.io.File.pathSeparator, entries);
  }

  private String runDynamicAttachProbe(String mode) throws Exception {
    return runProbeWithoutAgent(
        new String[] {
          "-cp",
          agentJar.toAbsolutePath() + java.io.File.pathSeparator + classpathWithoutBridge(),
          DynamicAttachProbe.class.getName(),
          mode,
          findClasspathJar("micrometer-tracing-bridge-otel-").toAbsolutePath().toString()
        });
  }

  private static void addBootLoader(JarOutputStream output) throws IOException {
    try (JarFile loader = new JarFile(findClasspathJar("spring-boot-loader-").toFile())) {
      java.util.Enumeration<JarEntry> entries = loader.entries();
      while (entries.hasMoreElements()) {
        JarEntry entry = entries.nextElement();
        if (!entry.isDirectory()
            && entry.getName().startsWith("org/springframework/boot/loader/")
            && !entry.getName().equals("module-info.class")) {
          try (InputStream input = loader.getInputStream(entry)) {
            addBytes(output, entry.getName(), input.readAllBytes());
          }
        }
      }
    }
  }

  private static Path findClasspathJar(String prefix) {
    String[] entries =
        System.getProperty("java.class.path")
            .split(java.util.regex.Pattern.quote(java.io.File.pathSeparator));
    for (String entry : entries) {
      Path path = Paths.get(entry);
      if (path.getFileName().toString().startsWith(prefix) && entry.endsWith(".jar")) {
        return path;
      }
    }
    throw new IllegalStateException("Could not find test classpath JAR with prefix " + prefix);
  }

  private static byte[] readProbeClass() throws IOException {
    try (InputStream input = StartupProbe.class.getResourceAsStream("/" + PROBE_CLASS_ENTRY)) {
      if (input == null) {
        throw new IllegalStateException("Could not find startup probe class resource");
      }
      return input.readAllBytes();
    }
  }

  private static void addBytes(JarOutputStream output, String name, byte[] contents)
      throws IOException {
    output.putNextEntry(new JarEntry(name));
    output.write(contents);
    output.closeEntry();
  }

  private static void addStoredBytes(JarOutputStream output, String name, byte[] contents)
      throws IOException {
    JarEntry entry = new JarEntry(name);
    CRC32 crc = new CRC32();
    crc.update(contents);
    entry.setMethod(JarEntry.STORED);
    entry.setSize(contents.length);
    entry.setCompressedSize(contents.length);
    entry.setCrc(crc.getValue());
    output.putNextEntry(entry);
    output.write(contents);
    output.closeEntry();
  }
}
