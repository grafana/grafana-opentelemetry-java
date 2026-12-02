/*
 * Copyright Grafana Labs
 * SPDX-License-Identifier: Apache-2.0
 */

package com.grafana.agent;

import io.opentelemetry.javaagent.OpenTelemetryAgent;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.lang.instrument.Instrumentation;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Enumeration;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarInputStream;
import java.util.jar.Manifest;

/** Starts the upstream agent unless the application includes Micrometer's OTel tracing bridge. */
public final class MicrometerBridgeAgent {

  private static final String BRIDGE_CLASS = "io/micrometer/tracing/otel/bridge/OtelTracer.class";
  private static final String SKIP_MESSAGE =
      "Grafana OpenTelemetry Java agent: Micrometer OTel bridge detected; skipping agent startup";

  private MicrometerBridgeAgent() {}

  public static void premain(String agentArgs, Instrumentation instrumentation) {
    if (shouldSkip(instrumentation, false)) {
      try {
        SpringBootOtlpConfiguration.applyStandardOtlpTraceEnvironmentVariables();
      } catch (RuntimeException ignored) {
        // Optional config mapping must not prevent the application from starting.
      }
      System.err.println(SKIP_MESSAGE);
      return;
    }
    OpenTelemetryAgent.premain(agentArgs, instrumentation);
  }

  public static void agentmain(String agentArgs, Instrumentation instrumentation) {
    agentmain(instrumentation, () -> OpenTelemetryAgent.agentmain(agentArgs, instrumentation));
  }

  static void agentmain(Instrumentation instrumentation, Runnable upstreamAgentMain) {
    if (shouldSkip(instrumentation, true)) {
      System.err.println(SKIP_MESSAGE);
      return;
    }
    upstreamAgentMain.run();
  }

  private static boolean shouldSkip(Instrumentation instrumentation, boolean checkLoadedClasses) {
    try {
      return isBridgeOnApplicationClasspath()
          || (checkLoadedClasses && isBridgeAlreadyLoaded(instrumentation));
    } catch (RuntimeException ignored) {
      // Detection is best effort; inspection failures must not abort application startup.
      return false;
    }
  }

  private static boolean isBridgeAlreadyLoaded(Instrumentation instrumentation) {
    for (Class<?> loadedClass : instrumentation.getAllLoadedClasses()) {
      if (loadedClass.getName().equals("io.micrometer.tracing.otel.bridge.OtelTracer")) {
        return true;
      }
    }
    return false;
  }

  private static boolean isBridgeOnApplicationClasspath() {
    return ClassLoader.getSystemResource(BRIDGE_CLASS) != null
        || containsBridge(
            System.getProperty("java.class.path", "")
                + File.pathSeparator
                + System.getProperty("jdk.module.path", ""))
        || containsBridge(System.getProperty("java.module.path", ""));
  }

  private static boolean containsBridge(String classPath) {
    for (String entry : classPath.split(java.util.regex.Pattern.quote(File.pathSeparator))) {
      try {
        if (entry.isEmpty()) {
          entry = ".";
        }
        if (entry.endsWith(File.separator + "*")) {
          if (containsBridgeInWildcard(entry)) {
            return true;
          }
        } else if (containsBridge(Paths.get(entry))) {
          return true;
        }
      } catch (RuntimeException ignored) {
        // Keep checking other classpath entries when one entry cannot be inspected.
      }
    }
    return false;
  }

  private static boolean containsBridgeInWildcard(String wildcard) {
    try (DirectoryStream<Path> jars =
        Files.newDirectoryStream(
            Paths.get(wildcard.substring(0, wildcard.length() - 2)), "*.jar")) {
      for (Path jar : jars) {
        if (containsBridge(jar)) {
          return true;
        }
      }
    } catch (IOException | SecurityException ignored) {
      // An unreadable classpath entry cannot be used as evidence that the bridge is present.
    }
    return false;
  }

  private static boolean containsBridge(Path path) {
    if (Files.isDirectory(path)) {
      return Files.isRegularFile(path.resolve(BRIDGE_CLASS));
    }
    if (!Files.isRegularFile(path)) {
      return false;
    }

    try (JarFile jar = new JarFile(path.toFile())) {
      if (jar.getJarEntry(BRIDGE_CLASS) != null) {
        return true;
      }
      if (jar.getJarEntry("BOOT-INF/classes/" + BRIDGE_CLASS) != null
          || jar.getJarEntry("WEB-INF/classes/" + BRIDGE_CLASS) != null) {
        return true;
      }
      if (!hasSpringBootNestedLibraries(jar)) {
        return false;
      }
      Enumeration<JarEntry> entries = jar.entries();
      while (entries.hasMoreElements()) {
        JarEntry entry = entries.nextElement();
        String name = entry.getName();
        if (entry.isDirectory()
            || !(name.startsWith("BOOT-INF/lib/")
                || name.startsWith("WEB-INF/lib/")
                || name.startsWith("WEB-INF/lib-provided/"))
            || !name.endsWith(".jar")
            || !isBridgeJarName(name.substring(name.lastIndexOf('/') + 1))) {
          continue;
        }
        try (InputStream nestedJar = jar.getInputStream(entry)) {
          if (containsBridge(nestedJar)) {
            return true;
          }
        }
      }
    } catch (IOException | SecurityException ignored) {
      // A malformed or unreadable classpath entry cannot be used as evidence of the bridge.
    }
    return false;
  }

  private static boolean hasSpringBootNestedLibraries(JarFile jar) throws IOException {
    if (jar.getJarEntry("BOOT-INF/lib/") != null
        || jar.getJarEntry("WEB-INF/lib/") != null
        || jar.getJarEntry("WEB-INF/lib-provided/") != null) {
      return true;
    }
    Manifest manifest = jar.getManifest();
    if (manifest == null) {
      return false;
    }
    String mainClass = manifest.getMainAttributes().getValue("Main-Class");
    return mainClass != null && mainClass.startsWith("org.springframework.boot.loader.");
  }

  private static boolean isBridgeJarName(String name) {
    return name.equals("micrometer-tracing-bridge-otel.jar")
        || name.startsWith("micrometer-tracing-bridge-otel-");
  }

  private static boolean containsBridge(InputStream nestedJar) throws IOException {
    try (JarInputStream input = new JarInputStream(nestedJar)) {
      JarEntry entry;
      while ((entry = input.getNextJarEntry()) != null) {
        if (BRIDGE_CLASS.equals(entry.getName())) {
          return true;
        }
      }
    }
    return false;
  }
}
