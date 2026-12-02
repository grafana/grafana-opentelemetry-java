/*
 * Copyright Grafana Labs
 * SPDX-License-Identifier: Apache-2.0
 */

package com.grafana.extensions.smoketest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.google.protobuf.ByteString;
import com.google.protobuf.InvalidProtocolBufferException;
import com.grafana.extensions.smoketest.fixture.MicrometerExportSmokeApplication;
import io.opentelemetry.proto.collector.trace.v1.ExportTraceServiceRequest;
import io.opentelemetry.proto.collector.trace.v1.ExportTraceServiceResponse;
import io.opentelemetry.proto.trace.v1.ResourceSpans;
import io.opentelemetry.proto.trace.v1.Span;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.file.Paths;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import org.junit.jupiter.api.Test;

class MicrometerExportPropagationSmokeTest {

  private static final String APP_MAIN = MicrometerExportSmokeApplication.class.getName();
  private static final String SKIP_MESSAGE =
      "Grafana OpenTelemetry Java agent: Micrometer OTel bridge detected; skipping agent startup";
  private static final String VERSION_LOG = "Grafana OpenTelemetry Javaagent: version=";
  private static final String AGENT_JAR =
      System.getProperty("io.opentelemetry.smoketest.agent.shadowJar.path");
  private static final Duration EXPORT_TIMEOUT = Duration.ofSeconds(20);

  private final OkHttpClient httpClient = new OkHttpClient();

  @Test
  void genericOtlpEndpointOverridesApplicationEndpointAndExportsRootTrace() throws Exception {
    try (OtlpHttpReceiver receiver = new OtlpHttpReceiver()) {
      Map<String, String> otlpEnvironment =
          Map.of(
              "OTEL_EXPORTER_OTLP_ENDPOINT", receiver.baseUrl("/collector/base/"),
              "OTEL_EXPORTER_OTLP_PROTOCOL", "http/protobuf",
              "OTEL_EXPORTER_OTLP_HEADERS", "x-smoke-tenant=smoke%20tenant");
      TracePair pair = startPair(otlpEnvironment);
      try {
        String response = call(pair.appA.url("/call"), null);
        assertThat(response).isEqualTo("child-ok");
        assertAgentSkipped(pair.appA);
        assertAgentSkipped(pair.appB);

        await()
            .atMost(EXPORT_TIMEOUT)
            .untilAsserted(() -> {
              SpanChain chain = receiver.findChainForServices("app-a", "app-b");
              assertThat(chain.traceId)
                  .hasSize(32)
                  .isNotEqualTo("00000000000000000000000000000000");
              assertThat(chain.root.getParentSpanId().size()).isZero();
              assertThat(chain.client.getParentSpanId()).isEqualTo(chain.root.getSpanId());
              assertThat(chain.child.getParentSpanId()).isEqualTo(chain.client.getSpanId());
              assertThat(chain.root.getTraceId()).isEqualTo(chain.client.getTraceId());
              assertThat(chain.root.getTraceId()).isEqualTo(chain.child.getTraceId());
              assertThat(receiver.paths()).containsOnly("/collector/base/v1/traces");
              assertThat(receiver.headerValues("x-smoke-tenant")).containsOnly("smoke tenant");
            });
      } finally {
        pair.close();
      }
    }
  }

  @Test
  void tracesSpecificOtlpEndpointAndHeadersOverrideGenericValuesAndPreserveRemoteParent()
      throws Exception {
    try (OtlpHttpReceiver receiver = new OtlpHttpReceiver()) {
      Map<String, String> otlpEnvironment =
          Map.of(
              "OTEL_EXPORTER_OTLP_ENDPOINT", "http://127.0.0.1:1/wrong-generic-endpoint",
              "OTEL_EXPORTER_OTLP_TRACES_ENDPOINT", receiver.baseUrl("/collector/traces"),
              "OTEL_EXPORTER_OTLP_PROTOCOL", "grpc",
              "OTEL_EXPORTER_OTLP_TRACES_PROTOCOL", "http/protobuf",
              "OTEL_EXPORTER_OTLP_HEADERS", "x-generic=must-not-be-sent",
              "OTEL_EXPORTER_OTLP_TRACES_HEADERS", "Authorization=Bearer%20smoke%2Ctoken");
      TracePair pair = startPair(otlpEnvironment);
      try {
        String incomingTraceId = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
        String incomingParentId = "bbbbbbbbbbbbbbbb";
        String response =
            call(pair.appA.url("/call"), "00-" + incomingTraceId + "-" + incomingParentId + "-01");
        assertThat(response).isEqualTo("child-ok");
        assertAgentSkipped(pair.appA);
        assertAgentSkipped(pair.appB);

        await()
            .atMost(EXPORT_TIMEOUT)
            .untilAsserted(() -> {
              SpanChain chain = receiver.findChain(incomingTraceId, "app-a", "app-b");
              assertThat(hex(chain.root.getParentSpanId())).isEqualTo(incomingParentId);
              assertThat(chain.client.getParentSpanId()).isEqualTo(chain.root.getSpanId());
              assertThat(chain.child.getParentSpanId()).isEqualTo(chain.client.getSpanId());
              assertThat(chain.root.getTraceId()).isEqualTo(chain.client.getTraceId());
              assertThat(chain.root.getTraceId()).isEqualTo(chain.child.getTraceId());
              assertThat(receiver.paths()).containsOnly("/collector/traces");
              assertThat(receiver.headerValues("authorization")).containsOnly("Bearer smoke,token");
              assertThat(receiver.headerValues("x-generic")).isEmpty();
            });
      } finally {
        pair.close();
      }
    }
  }

  @Test
  void leavesApplicationEndpointAloneWhenNoOtlpEndpointIsSupplied() throws Exception {
    ChildApp app =
        ChildApp.start("app-no-otlp-endpoint", freePort(), "http://127.0.0.1:1", Map.of());
    try {
      app.awaitReady();
      assertThat(call(app.url("/config"), null))
          .isEqualTo("http://127.0.0.1:1/application-configured");
      assertAgentSkipped(app);
    } finally {
      app.close();
    }
  }

  private TracePair startPair(Map<String, String> otlpEnvironment) throws Exception {
    int portB = freePort();
    int portA = freePort();
    ChildApp appB = null;
    ChildApp appA = null;
    try {
      appB = ChildApp.start("app-b", portB, "http://127.0.0.1:" + portA, otlpEnvironment);
      appA = ChildApp.start("app-a", portA, "http://127.0.0.1:" + portB, otlpEnvironment);
      appB.awaitReady();
      appA.awaitReady();
      return new TracePair(appA, appB);
    } catch (Exception | Error failure) {
      if (appA != null) {
        appA.close();
      }
      if (appB != null) {
        appB.close();
      }
      throw failure;
    }
  }

  private String call(String url, String traceparent) throws IOException {
    Request.Builder request = new Request.Builder().url(url).get();
    if (traceparent != null) {
      request.header("traceparent", traceparent);
    }
    try (Response response = httpClient.newCall(request.build()).execute()) {
      assertThat(response.code()).isEqualTo(200);
      return response.body().string();
    }
  }

  private static void assertAgentSkipped(ChildApp app) {
    String logs = app.logs();
    assertThat(logs).contains(SKIP_MESSAGE).doesNotContain(VERSION_LOG);
  }

  private static int freePort() throws IOException {
    try (ServerSocket socket = new ServerSocket(0, 0, InetAddress.getLoopbackAddress())) {
      return socket.getLocalPort();
    }
  }

  private static String hex(ByteString bytes) {
    StringBuilder result = new StringBuilder(bytes.size() * 2);
    for (byte value : bytes.toByteArray()) {
      result.append(String.format("%02x", value & 0xff));
    }
    return result.toString();
  }

  private static final class TracePair implements AutoCloseable {
    private final ChildApp appA;
    private final ChildApp appB;

    private TracePair(ChildApp appA, ChildApp appB) {
      this.appA = appA;
      this.appB = appB;
    }

    @Override
    public void close() {
      appA.close();
      appB.close();
    }
  }

  private static final class ChildApp implements AutoCloseable {
    private final Process process;
    private final List<String> output = new CopyOnWriteArrayList<>();
    private final BlockingQueue<String> ready = new LinkedBlockingQueue<>();
    private volatile String readyLine;

    private ChildApp(Process process) {
      this.process = process;
      Thread reader =
          new Thread(
              () -> {
                try (BufferedReader lines =
                    new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                  String line;
                  while ((line = lines.readLine()) != null) {
                    output.add(line);
                    if (line.startsWith("APP_READY ")) {
                      readyLine = line;
                      ready.offer(line);
                    }
                  }
                } catch (IOException e) {
                  output.add("LOG_READER_ERROR " + e.getMessage());
                }
              },
              "boot3-smoke-log-reader");
      reader.setDaemon(true);
      reader.start();
    }

    static ChildApp start(
        String serviceName, int port, String peerUrl, Map<String, String> otlpEnvironment)
        throws IOException {
      List<String> command = new ArrayList<>();
      command.add(Paths.get(System.getProperty("java.home"), "bin", "java").toString());
      command.add("-javaagent:" + AGENT_JAR);
      // This app setting must lose to supplied standard OTLP configuration without an opt-in.
      command.add("-Dmanagement.otlp.tracing.endpoint=http://127.0.0.1:1/application-configured");
      command.add("-Dserver.port=" + port);
      command.add("-Dspring.application.name=" + serviceName);
      command.add("-Dpeer.url=" + peerUrl);
      command.add("-Dmanagement.tracing.sampling.probability=1.0");
      command.add("-Dmanagement.otlp.tracing.export.enabled=true");
      command.add("-cp");
      command.add(System.getProperty("java.class.path"));
      command.add(APP_MAIN);

      ProcessBuilder processBuilder = new ProcessBuilder(command).redirectErrorStream(true);
      Map<String, String> environment = processBuilder.environment();
      environment.keySet().removeIf(key -> key.startsWith("OTEL_"));
      environment.putAll(otlpEnvironment);
      Process process = processBuilder.start();
      return new ChildApp(process);
    }

    void awaitReady() throws InterruptedException {
      String marker = ready.poll(45, TimeUnit.SECONDS);
      assertThat(marker).as("Spring Boot application ready marker; logs: %s", logs()).isNotNull();
      assertThat(process.isAlive()).isTrue();
    }

    String url(String path) {
      int port = Integer.parseInt(readyLine.substring(readyLine.lastIndexOf('=') + 1));
      return "http://127.0.0.1:" + port + path;
    }

    String logs() {
      return String.join("\n", output);
    }

    @Override
    public void close() {
      process.destroy();
      try {
        if (!process.waitFor(5, TimeUnit.SECONDS)) {
          process.destroyForcibly();
          process.waitFor(5, TimeUnit.SECONDS);
        }
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        process.destroyForcibly();
      }
    }
  }

  private static final class OtlpHttpReceiver implements AutoCloseable {
    private final com.sun.net.httpserver.HttpServer server;
    private final List<ReceivedExport> exports = new CopyOnWriteArrayList<>();
    private final AtomicReference<Throwable> failure = new AtomicReference<>();

    private OtlpHttpReceiver() throws IOException {
      server =
          com.sun.net.httpserver.HttpServer.create(
              new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
      server.createContext("/", this::receive);
      server.start();
    }

    String baseUrl(String path) {
      return "http://127.0.0.1:" + server.getAddress().getPort() + path;
    }

    private void receive(com.sun.net.httpserver.HttpExchange exchange) throws IOException {
      try {
        if (!exchange.getRequestMethod().equals("POST")) {
          exchange.sendResponseHeaders(405, -1);
          return;
        }
        ExportTraceServiceRequest request =
            ExportTraceServiceRequest.parseFrom(exchange.getRequestBody().readAllBytes());
        exports.add(
            new ReceivedExport(
                exchange.getRequestURI().getPath(),
                exchange.getRequestHeaders().getFirst("Authorization"),
                exchange.getRequestHeaders().getFirst("x-smoke-tenant"),
                exchange.getRequestHeaders().getFirst("x-generic"),
                request));
        byte[] response = ExportTraceServiceResponse.getDefaultInstance().toByteArray();
        exchange.getResponseHeaders().set("Content-Type", "application/x-protobuf");
        exchange.sendResponseHeaders(200, response.length);
        exchange.getResponseBody().write(response);
      } catch (InvalidProtocolBufferException e) {
        failure.set(e);
        exchange.sendResponseHeaders(400, -1);
      } finally {
        exchange.close();
      }
    }

    SpanChain findChain(String traceId, String serviceA, String serviceB) {
      Throwable receiverFailure = failure.get();
      if (receiverFailure != null) {
        throw new AssertionError("OTLP receiver could not parse export", receiverFailure);
      }
      List<SpanRecord> spans =
          exports.stream()
              .flatMap(export -> export.request.getResourceSpansList().stream())
              .flatMap(resourceSpans -> toSpanRecords(resourceSpans).stream())
              .filter(span -> span.traceId.equals(traceId))
              .collect(Collectors.toList());
      SpanRecord root = findSpan(spans, serviceA, Span.SpanKind.SPAN_KIND_SERVER);
      SpanRecord client = findSpan(spans, serviceA, Span.SpanKind.SPAN_KIND_CLIENT);
      SpanRecord child = findSpan(spans, serviceB, Span.SpanKind.SPAN_KIND_SERVER);
      return new SpanChain(traceId, root.span, client.span, child.span);
    }

    SpanChain findChainForServices(String serviceA, String serviceB) {
      List<SpanRecord> spans = allSpans();
      SpanRecord root = findSpan(spans, serviceA, Span.SpanKind.SPAN_KIND_SERVER);
      return chainForTrace(spans, root.traceId, serviceA, serviceB);
    }

    private List<SpanRecord> allSpans() {
      Throwable receiverFailure = failure.get();
      if (receiverFailure != null) {
        throw new AssertionError("OTLP receiver could not parse export", receiverFailure);
      }
      return exports.stream()
          .flatMap(export -> export.request.getResourceSpansList().stream())
          .flatMap(resourceSpans -> toSpanRecords(resourceSpans).stream())
          .collect(Collectors.toList());
    }

    private static SpanChain chainForTrace(
        List<SpanRecord> spans, String traceId, String serviceA, String serviceB) {
      List<SpanRecord> traceSpans =
          spans.stream().filter(span -> span.traceId.equals(traceId)).collect(Collectors.toList());
      SpanRecord root = findSpan(traceSpans, serviceA, Span.SpanKind.SPAN_KIND_SERVER);
      SpanRecord client = findSpan(traceSpans, serviceA, Span.SpanKind.SPAN_KIND_CLIENT);
      SpanRecord child = findSpan(traceSpans, serviceB, Span.SpanKind.SPAN_KIND_SERVER);
      return new SpanChain(traceId, root.span, client.span, child.span);
    }

    private static SpanRecord findSpan(
        List<SpanRecord> spans, String serviceName, Span.SpanKind kind) {
      return spans.stream()
          .filter(span -> span.serviceName.equals(serviceName) && span.span.getKind() == kind)
          .map(span -> new SpanRecord(span.serviceName, span.traceId, span.span))
          .findFirst()
          .orElseThrow(() -> new AssertionError("Expected " + kind + " span for " + serviceName));
    }

    private static List<SpanRecord> toSpanRecords(ResourceSpans resourceSpans) {
      String serviceName =
          resourceSpans.getResource().getAttributesList().stream()
              .filter(attribute -> attribute.getKey().equals("service.name"))
              .map(attribute -> attribute.getValue().getStringValue())
              .findFirst()
              .orElse("");
      return resourceSpans.getScopeSpansList().stream()
          .flatMap(scopeSpans -> scopeSpans.getSpansList().stream())
          .map(span -> new SpanRecord(serviceName, hex(span.getTraceId()), span))
          .collect(Collectors.toList());
    }

    List<String> paths() {
      return exports.stream().map(export -> export.path).distinct().collect(Collectors.toList());
    }

    List<String> headerValues(String name) {
      return exports.stream()
          .map(export -> {
            if (name.equalsIgnoreCase("authorization")) {
              return export.authorization;
            }
            if (name.equalsIgnoreCase("x-smoke-tenant")) {
              return export.tenant;
            }
            if (name.equalsIgnoreCase("x-generic")) {
              return export.generic;
            }
            return null;
          })
          .filter(value -> value != null)
          .distinct()
          .collect(Collectors.toList());
    }

    @Override
    public void close() {
      server.stop(0);
    }
  }

  private static final class ReceivedExport {
    private final String path;
    private final String authorization;
    private final String tenant;
    private final String generic;
    private final ExportTraceServiceRequest request;

    private ReceivedExport(
        String path,
        String authorization,
        String tenant,
        String generic,
        ExportTraceServiceRequest request) {
      this.path = path;
      this.authorization = authorization;
      this.tenant = tenant;
      this.generic = generic;
      this.request = request;
    }
  }

  private static final class SpanRecord {
    private final String serviceName;
    private final String traceId;
    private final Span span;

    private SpanRecord(String serviceName, String traceId, Span span) {
      this.serviceName = serviceName;
      this.traceId = traceId;
      this.span = span;
    }
  }

  private static final class SpanChain {
    private final String traceId;
    private final Span root;
    private final Span client;
    private final Span child;

    private SpanChain(String traceId, Span root, Span client, Span child) {
      this.traceId = traceId;
      this.root = root;
      this.client = client;
      this.child = child;
    }
  }
}
