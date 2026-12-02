/*
 * Copyright Grafana Labs
 * SPDX-License-Identifier: Apache-2.0
 */

package com.grafana.agent;

/** Main class packaged into a Spring Boot-layout fixture to verify agent startup behavior. */
public final class StartupProbe {

  private StartupProbe() {}

  public static void main(String[] args) {
    System.out.println("PROBE_APP_MAIN_REACHED");
  }
}
