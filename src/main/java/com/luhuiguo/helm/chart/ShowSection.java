// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.chart;

/** Sections available for offline chart inspection via {@link ChartClient#show(ShowRequest)}. */
public enum ShowSection {
  /** Chart metadata ({@code Chart.yaml}). */
  CHART,
  /** Default values file ({@code values.yaml}). */
  VALUES,
  /** Chart README file. */
  README,
  /** CustomResourceDefinition files under {@code crds/} (including vendored subcharts). */
  CRDS,
  /** All sections combined. */
  ALL
}
