# Micrometer tracing with Alloy configuration

> **Local experiment:** This document describes the local `micrometer-export`
> experiment, not a released or supported feature. It has been exercised with
> Spring Boot 3.5.6 only.

When `micrometer-tracing-bridge-otel` is present, the Grafana Java agent skips
its own SDK initialization. In this experiment, `premain` first maps supplied
OTLP environment variables to Spring Boot's `management.otlp.tracing.*` system
properties. The application's own Micrometer/OpenTelemetry SDK and exporter
then handle tracing; the agent does not instantiate another SDK.

The mapping is automatic when the bridge is detected; there is no opt-in flag.
An injected endpoint intentionally replaces the endpoint in ordinary app
configuration. If Alloy supplies no endpoint, the mapping leaves the app's
endpoint alone and does not invent one. It runs only at JVM startup, before
Spring creates its configuration environment; attaching the agent later does
not reconfigure an already-running app.

## Environment mapping

- `OTEL_EXPORTER_OTLP_TRACES_ENDPOINT` takes precedence over
  `OTEL_EXPORTER_OTLP_ENDPOINT`. The signal-specific URL is used as-is. The
  generic endpoint is treated as an HTTP base URL and `/v1/traces` is appended
  to its existing path.
- `OTEL_EXPORTER_OTLP_TRACES_PROTOCOL` takes precedence over
  `OTEL_EXPORTER_OTLP_PROTOCOL`. `http/protobuf` maps to Spring's `http`
  transport; `grpc` maps to `grpc` and is not given an HTTP path suffix. With
  no protocol variable, the mapper leaves Spring's transport setting unchanged;
  generic endpoints still get the HTTP `/v1/traces` suffix. Supply a protocol
  when the existing app transport is gRPC. Unsupported values, including
  `http/json`, skip the entire mapping.
- Non-empty `OTEL_EXPORTER_OTLP_TRACES_HEADERS` takes precedence over
  `OTEL_EXPORTER_OTLP_HEADERS`. The selected comma-separated, URL-encoded
  headers become Spring map properties such as
  `management.otlp.tracing.headers[Authorization]`. Header values are not
  logged by the mapping. Because these are JVM system properties, process-level
  tools may still be able to inspect them. Existing app header-map entries are
  not cleared, so do not treat this experiment as a complete auth-policy
  replacement.

Example generic HTTP configuration:

```shell
export OTEL_EXPORTER_OTLP_ENDPOINT='https://alloy.example:4318/custom-base'
export OTEL_EXPORTER_OTLP_PROTOCOL='http/protobuf'
export OTEL_EXPORTER_OTLP_HEADERS='Authorization=Bearer%20token'
```

This maps to `https://alloy.example:4318/custom-base/v1/traces`, HTTP transport,
and the decoded Authorization header. A signal-specific traces endpoint is
used exactly as supplied, without appending `/v1/traces`.

## Application requirements and limits

The application still owns Micrometer SDK setup, sampling, resources, and
instrumentation. For OTLP trace export it needs, at minimum, Spring Boot
Actuator, `micrometer-tracing-bridge-otel`, and
`opentelemetry-exporter-otlp`. Propagation also requires instrumented
application operations; for example, use Spring Boot's observation-aware
`RestClient.Builder` for outbound HTTP requests. Endpoint mapping alone does not
create spans or add instrumentation.

Spring gives command-line arguments and `SPRING_APPLICATION_JSON` (or its
`spring.application.json` system property) higher precedence than ordinary Java
system properties. A conflicting
`--management.otlp.tracing.endpoint` argument or
`management.otlp.tracing.endpoint` in `SPRING_APPLICATION_JSON` can therefore
still win over the mapped Alloy endpoint. Remove such a conflict if Alloy is to
remain authoritative. Boot 4 and other app configuration patterns are not
validated here; gRPC translation is implemented but the smoke proof below
exercises HTTP/protobuf only.

## Local smoke proof

Run the focused experiment with:

```shell
SMOKE_TEST_JAVA_VERSION=21 ./gradlew :smoke-tests:test --tests '*MicrometerExportPropagationSmokeTest'
```

The environment variable opens the smoke-test task's documented gate; the
fixture launches two real Spring Boot 3.5.6 JVMs and an in-process OTLP
HTTP/protobuf receiver. It verifies endpoint override and path handling, a
Micrometer-exported A-server → A-client → B-server trace with correct parentage,
both without incoming context and with a known `traceparent`, and preservation
of the app endpoint when no Alloy endpoint is supplied. The local run used
Temurin 25.0.5.1 for those child JVMs; it is not the container-based
TestContainers smoke test.
