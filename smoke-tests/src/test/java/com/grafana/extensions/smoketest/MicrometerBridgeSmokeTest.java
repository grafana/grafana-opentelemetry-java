/*
 * Copyright Grafana Labs
 * SPDX-License-Identifier: Apache-2.0
 */

package com.grafana.extensions.smoketest;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Paths;
import java.time.Duration;
import okhttp3.Request;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.utility.MountableFile;

class MicrometerBridgeSmokeTest extends SmokeTest {

  private static final String SKIP_MESSAGE =
      "Grafana OpenTelemetry Java agent: Micrometer OTel bridge detected; skipping agent startup";
  private static final String VERSION_LOG = "Grafana OpenTelemetry Javaagent: version=";
  private static final String MICROMETER_BRIDGE_JAR =
      System.getProperty("io.opentelemetry.smoketest.micrometerBridge.jar");

  @Override
  protected String getTargetImage(int jdk) {
    return "ghcr.io/open-telemetry/opentelemetry-java-instrumentation/smoke-test-spring-boot:jdk"
        + jdk
        + "-20240214.7897623950";
  }

  @Override
  protected void customizeTarget(GenericContainer<?> target) {
    // The pinned image uses /app/libs/* on its application classpath for all supported JDKs.
    target.withCopyFileToContainer(
        MountableFile.forHostPath(MICROMETER_BRIDGE_JAR),
        "/app/libs/" + Paths.get(MICROMETER_BRIDGE_JAR).getFileName());
  }

  @Test
  void skipsAgentStartupWhenMicrometerBridgeIsOnTheApplicationClasspath() throws Exception {
    startTarget();
    String response = makeGreetingCall();

    assertThat(response).isEqualTo("Hi!");
    assertThat(target.getLogs()).contains(SKIP_MESSAGE).doesNotContain(VERSION_LOG);
    assertNoTelemetryFor(Duration.ofSeconds(5));
  }

  private String makeGreetingCall() {
    String url = String.format("http://localhost:%d/greeting", target.getMappedPort(8080));
    return makeCall(new Request.Builder().url(url).get().build());
  }
}
