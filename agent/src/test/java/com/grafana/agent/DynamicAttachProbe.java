/*
 * Copyright Grafana Labs
 * SPDX-License-Identifier: Apache-2.0
 */

package com.grafana.agent;

import java.lang.instrument.Instrumentation;
import java.lang.reflect.Proxy;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Paths;

/** Exercises the agent's dynamic-attach decision in an isolated child JVM. */
public final class DynamicAttachProbe {

  private DynamicAttachProbe() {}

  public static void main(String[] args) throws Exception {
    Class<?>[] loadedClasses;
    if (args[0].equals("loaded")) {
      URL bridgeJar = Paths.get(args[1]).toUri().toURL();
      try (URLClassLoader bridgeClassLoader =
          new URLClassLoader(new URL[] {bridgeJar}, ClassLoader.getSystemClassLoader())) {
        loadedClasses =
            new Class<?>[] {
              Class.forName(
                  "io.micrometer.tracing.otel.bridge.OtelTracer", false, bridgeClassLoader)
            };
        invokeAgentMain(loadedClasses);
      }
    } else {
      invokeAgentMain(new Class<?>[0]);
    }
    System.out.println("ATTACH_PROBE_MAIN_REACHED");
  }

  private static void invokeAgentMain(Class<?>[] loadedClasses) {
    Instrumentation instrumentation =
        (Instrumentation)
            Proxy.newProxyInstance(
                DynamicAttachProbe.class.getClassLoader(),
                new Class<?>[] {Instrumentation.class},
                (proxy, method, args) -> {
                  if (method.getName().equals("getAllLoadedClasses")) {
                    return loadedClasses;
                  }
                  return null;
                });
    MicrometerBridgeAgent.agentmain(
        instrumentation, () -> System.out.println("UPSTREAM_DELEGATED"));
  }
}
