/*
 * Copyright Grafana Labs
 * SPDX-License-Identifier: Apache-2.0
 */

package com.grafana.extensions.smoketest.fixture;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.web.context.WebServerInitializedEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClient;

@SpringBootApplication
public class MicrometerExportSmokeApplication {

  public static void main(String[] args) {
    SpringApplication.run(MicrometerExportSmokeApplication.class, args);
  }

  @Bean
  ApplicationListener<WebServerInitializedEvent> readyLogger(Environment environment) {
    return event ->
        System.out.printf(
            "APP_READY name=%s port=%d%n",
            environment.getProperty("spring.application.name"), event.getWebServer().getPort());
  }
}

@RestController
class SmokeController {

  private final RestClient.Builder restClientBuilder;
  private final Environment environment;

  SmokeController(RestClient.Builder restClientBuilder, Environment environment) {
    this.restClientBuilder = restClientBuilder;
    this.environment = environment;
  }

  @GetMapping("/child")
  String child() {
    return "child-ok";
  }

  @GetMapping("/config")
  String config() {
    return environment.getProperty("management.otlp.tracing.endpoint", "<unset>");
  }

  @GetMapping("/call")
  String call() {
    String peerUrl = environment.getRequiredProperty("peer.url");
    return restClientBuilder.build().get().uri(peerUrl + "/child").retrieve().body(String.class);
  }
}
