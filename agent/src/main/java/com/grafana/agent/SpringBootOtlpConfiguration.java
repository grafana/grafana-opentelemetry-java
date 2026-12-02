/*
 * Copyright Grafana Labs
 * SPDX-License-Identifier: Apache-2.0
 */

package com.grafana.agent;

import java.io.UnsupportedEncodingException;
import java.net.URLDecoder;

/** Maps Alloy-provided OTLP trace settings to Spring Boot's Micrometer tracing properties. */
final class SpringBootOtlpConfiguration {

  private static final String TRACES_ENDPOINT = "OTEL_EXPORTER_OTLP_TRACES_ENDPOINT";
  private static final String GENERIC_ENDPOINT = "OTEL_EXPORTER_OTLP_ENDPOINT";
  private static final String TRACES_PROTOCOL = "OTEL_EXPORTER_OTLP_TRACES_PROTOCOL";
  private static final String GENERIC_PROTOCOL = "OTEL_EXPORTER_OTLP_PROTOCOL";
  private static final String TRACES_HEADERS = "OTEL_EXPORTER_OTLP_TRACES_HEADERS";
  private static final String GENERIC_HEADERS = "OTEL_EXPORTER_OTLP_HEADERS";

  private static final String BOOT_ENDPOINT = "management.otlp.tracing.endpoint";
  private static final String BOOT_TRANSPORT = "management.otlp.tracing.transport";
  private static final String BOOT_HEADERS_PREFIX = "management.otlp.tracing.headers[";

  private SpringBootOtlpConfiguration() {}

  static void applyAlloyConfiguration() {
    String protocol = firstNonEmpty(TRACES_PROTOCOL, GENERIC_PROTOCOL);
    if (protocol != null && !protocol.equals("grpc") && !protocol.equals("http/protobuf")) {
      // Spring Boot's Micrometer OTLP exporter does not support OTLP/HTTP JSON.
      return;
    }

    String tracesEndpoint = System.getenv(TRACES_ENDPOINT);
    String genericEndpoint = System.getenv(GENERIC_ENDPOINT);
    if (isPresent(tracesEndpoint)) {
      System.setProperty(BOOT_ENDPOINT, tracesEndpoint);
    } else if (isPresent(genericEndpoint)) {
      System.setProperty(
          BOOT_ENDPOINT,
          protocol != null && protocol.equals("grpc")
              ? genericEndpoint
              : appendTracesPath(genericEndpoint));
    }

    if (protocol != null) {
      System.setProperty(BOOT_TRANSPORT, protocol.equals("grpc") ? "grpc" : "http");
    }

    String headers = firstNonEmpty(TRACES_HEADERS, GENERIC_HEADERS);
    applyHeaders(headers);
  }

  private static String appendTracesPath(String endpoint) {
    return endpoint.endsWith("/") ? endpoint + "v1/traces" : endpoint + "/v1/traces";
  }

  private static String firstNonEmpty(String first, String fallback) {
    String value = System.getenv(first);
    if (!isPresent(value)) {
      value = System.getenv(fallback);
    }
    return isPresent(value) ? value : null;
  }

  private static boolean isPresent(String value) {
    return value != null && !value.isEmpty();
  }

  private static void applyHeaders(String headers) {
    if (!isPresent(headers)) {
      return;
    }
    for (String header : headers.split(",")) {
      int separator = header.indexOf('=');
      if (separator <= 0) {
        continue;
      }
      try {
        String name = decode(header.substring(0, separator));
        String value = decode(header.substring(separator + 1));
        if (!name.isEmpty()) {
          System.setProperty(BOOT_HEADERS_PREFIX + name + "]", value);
        }
      } catch (IllegalArgumentException ignored) {
        // A malformed encoded header must not interrupt application startup.
      }
    }
  }

  private static String decode(String value) {
    try {
      return URLDecoder.decode(value, "UTF-8");
    } catch (UnsupportedEncodingException ignored) {
      return value;
    }
  }
}
