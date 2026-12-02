<!-- markdownlint-disable -->
<p>
  <img src="https://upload.wikimedia.org/wikipedia/commons/3/3b/Grafana_icon.svg" alt="Grafana logo" height="70"/ >
  <img src="https://opentelemetry.io/img/logos/opentelemetry-logo-nav.png" alt="OpenTelemetry logo" width="70"/ >
</p>
<!-- markdownlint-enable -->

# Grafana OpenTelemetry Distribution for Java

[![Build](https://github.com/grafana/grafana-opentelemetry-java/actions/workflows/build.yml/badge.svg?branch=main)](https://github.com/grafana/grafana-opentelemetry-java/actions/workflows/build.yml)
[![Slack](https://img.shields.io/badge/join%20slack-%23app--o11y-brightgreen.svg?logo=slack)](https://grafana.slack.com/archives/C05E87XRK3J)

## About

Grafana Distribution of [OpenTelemetry Instrumentation for Java] -
optimized for [Grafana Cloud Application Observability].

![Application Observability](https://grafana.com/media/blog/otel-distro-java/application-observability-grafana-cloud-overview-go.png)

This project provides a Java agent JAR that can be attached to any Java 8+ application and dynamically
injects bytecode to capture telemetry from a number of popular libraries and frameworks.

Why use this distribution instead of [OpenTelemetry Instrumentation for Java] (upstream) directly?

- **Easy to get started**: This distribution is optimized for [Grafana Cloud Application Observability] -
  you can get started with just a few environment variables.
- **Fully Compatible**: This distribution is fully compatible with upstream -
  you can use all configuration options of upstream.
- **Optimized for Application Observability and Alloy**: No need to tweak any configuration settings
  if you use the latest version of Alloy.
- **Fast Bugfixes**: We can fix bugs faster without waiting for the next release of
  upstream.
- **Cost Optimized**: You can save costs by sending only the metrics that are actually used by the dashboards in
  [Grafana Cloud Application Observability]
  ([opt-in docs]).

> **Open Source Friendly**:
>
> - You can use [OpenTelemetry Instrumentation for Java] directly for [Grafana Cloud Application Observability] -
>   this distribution is just a convenience wrapper.
>   You can find more information [how to send telemetry data to Grafana Cloud Databases].
> - You can use this distribution for any OpenTelemetry use case, not just Grafana Cloud.
> - You can migrate from this distribution to OpenTelemetry Instrumentation for Java as explained
>   [below](README.md#migrating-to-opentelemetry-instrumentation-for-java).

## Documentation

The documentation can be found in
[OpenTelemetry / Instrument an Application / Grafana Java
Agent](https://grafana.com/docs/opentelemetry/instrument/grafana-java/).

### Compatibility

- Java 8+
- Spring Boot 2.7+
  - Older Spring Boot versions also mostly work, but this is not tested explicitly

### Micrometer OTel tracing bridge

At agent startup or dynamic attach, this distribution checks for
`io.micrometer:micrometer-tracing-bridge-otel` and skips initialization of the
Java agent when that bridge is present. The check recognizes the bridge class
on the application classpath (including manifest `Class-Path` entries), among
already-loaded classes when attached, and in standard Spring Boot executable
JAR dependencies. It is based on dependency presence, not whether Micrometer
tracing is active; an unused bridge dependency also prevents this agent from
starting. This disables this agent's SDK; the application owns its Micrometer
SDK. A proposed Spring Boot compatibility mapping for standard OTLP exporter
environment variables is described in [OpenTelemetry export configuration for
Spring Boot](docs/micrometer-tracing.md). Renamed nested dependency JARs are not
detected.

### Migrating to OpenTelemetry Instrumentation for Java

Follow these steps if you want to migrate from this distribution to the upstream project
OpenTelemetry Instrumentation for Java:

- If you use
  [Data Saver],
  you can filter the metrics in the OpenTelemetry Collector instead
  ([docs](https://opentelemetry.io/docs/collector/transforming-telemetry/#basic-filtering)).
- Add the environment variables below for the best experience with Application Observability:

```shell
export OTEL_INSTRUMENTATION_MICROMETER_BASE_TIME_UNIT=s
export OTEL_INSTRUMENTATION_LOG4J_APPENDER_EXPERIMENTAL_LOG_ATTRIBUTES=true
export OTEL_INSTRUMENTATION_LOGBACK_APPENDER_EXPERIMENTAL_LOG_ATTRIBUTES=true
```

## Software bill of materials

`./gradlew :agent:shadowJar` embeds one SBOM file at
`META-INF/sbom/opentelemetry-javaagent.spdx.json`. This is the SPDX inventory
published with the matching upstream OpenTelemetry Java agent version. Its
contents are copied unchanged, without filtering, merging, or generating another
SBOM. The `.spdx.json` filename suffix allows Xray to import its inventory.

The embedded SBOM describes the upstream agent and its shaded dependencies.
`META-INF/maven/com.grafana/grafana-opentelemetry-java/pom.xml` identifies the
containing JAR as the Grafana distribution. Upstream internal modules without
Maven package URLs can still appear as generic components in Xray.

Coverage depends on the upstream SPDX inventory; it does not describe the
Grafana-specific extensions or any future dependencies added by this distribution.

## Community

To engage with the Grafana Cloud Application Observability community:

- Chat with us on our community Slack channel. To invite yourself to the
  Grafana Slack, visit [https://slack.grafana.com/](https://slack.grafana.com)
  and join the [#application-observability](https://grafana.slack.com/archives/C05E87XRK3J) channel.
- Ask questions on the [Discussions page](https://github.com/grafana/grafana-opentelemetry-java/discussions).
- [File an issue](https://github.com/grafana/grafana-opentelemetry-java/issues/new)
  for bugs, enhancements, and feature suggestions.

[OpenTelemetry Instrumentation for Java]: https://github.com/open-telemetry/opentelemetry-java-instrumentation
[Grafana Cloud Application Observability]: https://grafana.com/docs/grafana-cloud/monitor-applications/application-observability/
[how to send telemetry data to Grafana Cloud Databases]: https://grafana.com/docs/opentelemetry/collector/send-otlp-to-grafana-cloud-databases/
[Data Saver]: https://grafana.com/docs/grafana-cloud/monitor-applications/application-observability/instrument/jvm/#data-saver
[opt-in docs]: https://grafana.com/docs/grafana-cloud/monitor-applications/application-observability/setup/instrument/java/configuration/#data-saver
