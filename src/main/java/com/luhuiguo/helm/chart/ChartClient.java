// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.chart;

import com.luhuiguo.helm.CancelToken;
import com.luhuiguo.helm.PackageResult;

/**
 * Offline Helm chart operations requiring no cluster connectivity or ambient credentials. All
 * inspection, rendering, linting, and values operations accept local directories, local {@code
 * .tgz} paths, or in-memory {@code .tgz} byte arrays via {@link com.luhuiguo.helm.ChartSource}.
 */
public interface ChartClient {

  /**
   * Inspects chart metadata, default values, README, or CRDs without rendering templates.
   *
   * @param request show request
   * @return selected chart sections
   */
  ShowResult show(ShowRequest request);

  /**
   * Renders chart templates offline with optional values, simulated Kubernetes capabilities, and
   * structured manifests/hooks/notes/CRDs output.
   *
   * @param request template request
   * @return structured rendered output
   */
  TemplateResult template(TemplateRequest request);

  /**
   * Renders chart templates offline with cooperative cancellation support.
   *
   * @param request template request
   * @param cancelToken optional cooperative cancellation token
   * @return structured rendered output
   */
  TemplateResult template(TemplateRequest request, CancelToken cancelToken);

  /**
   * Packages an unpacked local chart directory into an in-memory verified {@code .tgz} archive.
   *
   * @param request package request
   * @return verified archive bytes, portable filename, and SHA-256
   */
  PackageResult packageChart(PackageRequest request);

  /**
   * Runs official Helm lint rules and returns actionable, scratch-path-sanitized diagnostics.
   *
   * @param request lint request
   * @return lint pass status and ordered diagnostics
   */
  LintResult lint(LintRequest request);

  /**
   * Coalesces chart default values with caller overrides using official Helm merge semantics.
   *
   * @param request coalesce request
   * @return coalesced values map and YAML
   */
  CoalesceValuesResult coalesceValues(CoalesceValuesRequest request);

  /**
   * Validates coalesced values against the chart's {@code values.schema.json}.
   *
   * @param request validation request
   * @return validation verdict and sanitized schema violation summary if invalid
   */
  ValidateValuesResult validateValues(ValidateValuesRequest request);

  /**
   * Scaffolds a new Helm v2 chart (equivalent to {@code helm create} or {@code helm create
   * --starter}) in private scratch and returns both the packaged {@code .tgz} archive and text
   * files.
   *
   * @param request chart scaffold request
   * @return packaged archive and scaffolded chart files
   */
  CreateChartResult createChart(CreateChartRequest request);
}
