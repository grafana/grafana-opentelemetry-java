# OpenTelemetry export configuration compatibility for Spring Boot

> **Proposed compatibility support:** This describes behavior in the open pull
> request; it is not yet a released feature. The end-to-end export proof uses
> Spring Boot 3.5.6 only.

## Why this matters when a Java agent is injected

Some applications already use Micrometer Tracing when their platform
automatically injects a Java agent—for example, an OpenTelemetry Operator or
another injector can add the agent, with a Collector receiving exported
telemetry. The goal is for those applications to keep producing coherent,
exported Micrometer traces. Starting a second SDK can create competing SDK and
trace-context ownership; simply skipping the injected agent can leave older
Spring Boot applications ignoring the standard OTLP settings supplied by that
injection workflow. This mapping lets the app-owned Micrometer SDK remain the
tracing owner while using those export settings. It does not add application
instrumentation or promise to fix every propagation issue.

## Why this compatibility mapping exists

Spring Boot 3.5.6 builds its Micrometer OTLP trace exporter from Boot's own
property-backed exporter configuration: the auto-configuration uses the OTLP
SDK exporter builders and supplies values from properties such as
`management.otlp.tracing.endpoint`. It does not use the OTLP SDK's environment
variable auto-configuration, so `OTEL_EXPORTER_OTLP_ENDPOINT` is not an alias
for that Spring property. For example, Spring's relaxed binding recognizes
`MANAGEMENT_OTLP_TRACING_ENDPOINT` as the environment form of
`management.otlp.tracing.endpoint`; the standard `OTEL_EXPORTER_OTLP_ENDPOINT`
is a different property. Spring Boot is tracking this class of gap in
[https://github.com/spring-projects/spring-boot/issues/48799](https://github.com/spring-projects/spring-boot/issues/48799).
The [Spring Boot 3.5.6 OTLP exporter
configuration](https://github.com/spring-projects/spring-boot/blob/v3.5.6/spring-boot-project/spring-boot-actuator-autoconfigure/src/main/java/org/springframework/boot/actuate/autoconfigure/tracing/otlp/OtlpTracingConfigurations.java)
shows the properties used by that exporter.

When `micrometer-tracing-bridge-otel` is present, this distribution skips its
own SDK initialization. Before returning from `premain`, it maps selected
standard OTLP trace exporter environment variables to Spring Boot system
properties. The application still owns and starts its Micrometer/OpenTelemetry
SDK and exporter; the agent does not instantiate another SDK. This is a
compatibility mapping for Spring Boot applications, not an Alloy-specific
integration: the mapper cannot identify which process or collector supplied
the standard `OTEL_*` variables.

The mapping is automatic when the bridge is detected; there is no opt-in flag.
When a standard OTLP endpoint is supplied, it takes precedence over the
application's ordinary endpoint configuration. If no endpoint is supplied,
the mapping leaves the application's endpoint alone and does not invent one.
It runs only at JVM startup, before Spring creates its configuration
environment; attaching the agent later does not reconfigure an already-running
application.

Spring Boot 4.1 release notes announce support for “most” OpenTelemetry
environment variables and link to a complete supported-variable list. This
mapping is not assumed to be needed or compatible with Boot 4.1; that release
has not been tested here. See [Spring Boot 4.1 release notes: Environment
Variables](https://github.com/spring-projects/spring-boot/wiki/Spring-Boot-4.1-Release-Notes#environment-variables)
and its linked documentation for version-specific behavior.

## Environment mapping

- `OTEL_EXPORTER_OTLP_TRACES_ENDPOINT` takes precedence over
  `OTEL_EXPORTER_OTLP_ENDPOINT`. The signal-specific URL is used as-is. The
  generic endpoint is treated as an HTTP base URL and `/v1/traces` is appended
  to its existing path. These are standard OpenTelemetry variable names; the
  mapping does not depend on Alloy being their source.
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
  not cleared, so do not treat this mapping as a complete auth-policy
  replacement.

Example generic HTTP configuration, regardless of which collector or process
provides these standard variables:

```shell
export OTEL_EXPORTER_OTLP_ENDPOINT='https://collector.example:4318/custom-base'
export OTEL_EXPORTER_OTLP_PROTOCOL='http/protobuf'
export OTEL_EXPORTER_OTLP_HEADERS='Authorization=Bearer%20token'
```

This maps to `https://collector.example:4318/custom-base/v1/traces`, HTTP
transport, and the decoded Authorization header. A signal-specific traces
endpoint is used exactly as supplied, without appending `/v1/traces`.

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
still win over the mapped endpoint. Remove such a conflict if the supplied
standard OTLP endpoint is to take precedence. gRPC translation is implemented
but the smoke proof below exercises HTTP/protobuf only.

## Local smoke proof

Run the focused experiment with:

```shell
SMOKE_TEST_JAVA_VERSION=21 ./gradlew :smoke-tests:test --tests '*MicrometerExportPropagationSmokeTest'
```

The environment variable opens the smoke-test task's documented gate; it does
not select the child-JVM runtime. The fixture launches two real Spring Boot
3.5.6 JVMs and an in-process OTLP HTTP/protobuf receiver. It verifies endpoint
override and path handling, a Micrometer-exported A-server → A-client → B-server
trace with correct parentage, both without incoming context and with a known
`traceparent`, and preservation of the app endpoint when no standard OTLP
endpoint is supplied. The local run used Temurin 25.0.5.1 for those child JVMs;
it is not the container-based TestContainers smoke test.
