// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.chart;

import com.luhuiguo.helm.CancelToken;
import com.luhuiguo.helm.ChartSource;
import com.luhuiguo.helm.PackageResult;
import com.luhuiguo.helm.ValuesInput;
import java.nio.file.Path;
import java.util.Objects;
import java.util.function.UnaryOperator;

/**
 * Helm chart operations requiring no ambient credentials. Inspection, rendering, linting, and
 * values operations accept local directories, local {@code .tgz} paths, or in-memory {@code .tgz}
 * byte arrays via {@link com.luhuiguo.helm.ChartSource}; {@link #template(TemplateRequest)} runs
 * offline by default and optionally supports read-only cluster {@code lookup} rendering when an
 * explicit {@link com.luhuiguo.helm.cluster.ClusterConnection} is supplied.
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
   * Inspects chart metadata, default values, README, or CRDs without rendering templates.
   *
   * @param source chart source (directory, archive path, or in-memory archive bytes)
   * @param section chart section to inspect
   * @return selected chart sections
   */
  default ShowResult show(ChartSource source, ShowSection section) {
    return show(ShowRequest.of(source, section));
  }

  /**
   * Renders chart templates (offline by default, or cluster-aware when {@link
   * TemplateRequest#clusterConnection()} is supplied) with optional values, post-rendering, and
   * structured manifests/hooks/notes/CRDs output.
   *
   * @param request template request
   * @return structured rendered output
   */
  TemplateResult template(TemplateRequest request);

  /**
   * Renders chart templates with cooperative cancellation support.
   *
   * @param request template request
   * @param cancelToken optional cooperative cancellation token
   * @return structured rendered output
   */
  TemplateResult template(TemplateRequest request, CancelToken cancelToken);

  /**
   * Renders chart templates offline with default options.
   *
   * @param source chart source
   * @param releaseName Helm release name
   * @param namespace Kubernetes namespace
   * @return structured rendered output
   */
  default TemplateResult template(ChartSource source, String releaseName, String namespace) {
    return template(TemplateRequest.builder(source, releaseName, namespace).build());
  }

  /**
   * Renders chart templates with options configured via a lambda builder operator.
   *
   * @param source chart source
   * @param releaseName Helm release name
   * @param namespace Kubernetes namespace
   * @param configurer template request builder operator that must return the supplied builder
   *     instance
   * @return structured rendered output
   */
  default TemplateResult template(
      ChartSource source,
      String releaseName,
      String namespace,
      UnaryOperator<TemplateRequest.Builder> configurer) {
    Objects.requireNonNull(configurer, "configurer");
    TemplateRequest.Builder builder = TemplateRequest.builder(source, releaseName, namespace);
    TemplateRequest.Builder updated =
        Objects.requireNonNull(configurer.apply(builder), "configurer returned null builder");
    if (updated != builder) {
      throw new IllegalArgumentException("configurer must return the supplied builder instance");
    }
    return template(updated.build());
  }

  /**
   * Packages an unpacked local chart directory into an in-memory verified {@code .tgz} archive.
   *
   * @param request package request
   * @return verified archive bytes, portable filename, and SHA-256
   */
  PackageResult packageChart(PackageRequest request);

  /**
   * Packages an unpacked local chart directory into an in-memory verified {@code .tgz} archive with
   * default options.
   *
   * @param chartPath absolute host path to the unpacked chart directory
   * @return verified archive bytes, portable filename, and SHA-256
   */
  default PackageResult packageChart(Path chartPath) {
    return packageChart(PackageRequest.of(chartPath));
  }

  /**
   * Packages an unpacked local chart directory with options configured via a lambda builder
   * operator.
   *
   * @param chartPath absolute host path to the unpacked chart directory
   * @param configurer package request builder operator that must return the supplied builder
   *     instance
   * @return verified archive bytes, portable filename, and SHA-256
   */
  default PackageResult packageChart(
      Path chartPath, UnaryOperator<PackageRequest.Builder> configurer) {
    Objects.requireNonNull(configurer, "configurer");
    PackageRequest.Builder builder = PackageRequest.builder(chartPath);
    PackageRequest.Builder updated =
        Objects.requireNonNull(configurer.apply(builder), "configurer returned null builder");
    if (updated != builder) {
      throw new IllegalArgumentException("configurer must return the supplied builder instance");
    }
    return packageChart(updated.build());
  }

  /**
   * Runs official Helm lint rules and returns actionable, scratch-path-sanitized diagnostics.
   *
   * @param request lint request
   * @return lint pass status and ordered diagnostics
   */
  LintResult lint(LintRequest request);

  /**
   * Runs official Helm lint rules against a chart source with default options.
   *
   * @param source chart source
   * @param namespace target namespace context
   * @return lint pass status and ordered diagnostics
   */
  default LintResult lint(ChartSource source, String namespace) {
    return lint(LintRequest.builder(source, namespace).build());
  }

  /**
   * Runs official Helm lint rules with options configured via a lambda builder operator.
   *
   * @param source chart source
   * @param namespace target namespace context
   * @param configurer lint request builder operator that must return the supplied builder instance
   * @return lint pass status and ordered diagnostics
   */
  default LintResult lint(
      ChartSource source, String namespace, UnaryOperator<LintRequest.Builder> configurer) {
    Objects.requireNonNull(configurer, "configurer");
    LintRequest.Builder builder = LintRequest.builder(source, namespace);
    LintRequest.Builder updated =
        Objects.requireNonNull(configurer.apply(builder), "configurer returned null builder");
    if (updated != builder) {
      throw new IllegalArgumentException("configurer must return the supplied builder instance");
    }
    return lint(updated.build());
  }

  /**
   * Coalesces chart default values with caller overrides using official Helm merge semantics.
   *
   * @param request coalesce request
   * @return coalesced values map and YAML
   */
  CoalesceValuesResult coalesceValues(CoalesceValuesRequest request);

  /**
   * Coalesces chart default values with caller overrides using official Helm merge semantics.
   *
   * @param source chart source
   * @param values caller values overrides
   * @return coalesced values map and YAML
   */
  default CoalesceValuesResult coalesceValues(ChartSource source, ValuesInput values) {
    return coalesceValues(CoalesceValuesRequest.of(source, values));
  }

  /**
   * Coalesces chart default values with overrides configured via a lambda builder operator.
   *
   * @param source chart source
   * @param valuesConfigurer values builder operator that must return the supplied builder instance
   * @return coalesced values map and YAML
   */
  default CoalesceValuesResult coalesceValues(
      ChartSource source, UnaryOperator<ValuesInput.Builder> valuesConfigurer) {
    Objects.requireNonNull(valuesConfigurer, "valuesConfigurer");
    ValuesInput.Builder builder = ValuesInput.builder();
    ValuesInput.Builder updated =
        Objects.requireNonNull(
            valuesConfigurer.apply(builder), "valuesConfigurer returned null builder");
    if (updated != builder) {
      throw new IllegalArgumentException(
          "valuesConfigurer must return the supplied builder instance");
    }
    return coalesceValues(CoalesceValuesRequest.of(source, updated.build()));
  }

  /**
   * Validates coalesced values against the chart's {@code values.schema.json}.
   *
   * @param request validation request
   * @return validation verdict and sanitized schema violation summary if invalid
   */
  ValidateValuesResult validateValues(ValidateValuesRequest request);

  /**
   * Validates coalesced values against the chart's {@code values.schema.json}.
   *
   * @param source chart source
   * @param values caller values overrides
   * @return validation verdict and sanitized schema violation summary if invalid
   */
  default ValidateValuesResult validateValues(ChartSource source, ValuesInput values) {
    return validateValues(ValidateValuesRequest.of(source, values));
  }

  /**
   * Validates coalesced values configured via a lambda builder operator against the chart's {@code
   * values.schema.json}.
   *
   * @param source chart source
   * @param valuesConfigurer values builder operator that must return the supplied builder instance
   * @return validation verdict and sanitized schema violation summary if invalid
   */
  default ValidateValuesResult validateValues(
      ChartSource source, UnaryOperator<ValuesInput.Builder> valuesConfigurer) {
    Objects.requireNonNull(valuesConfigurer, "valuesConfigurer");
    ValuesInput.Builder builder = ValuesInput.builder();
    ValuesInput.Builder updated =
        Objects.requireNonNull(
            valuesConfigurer.apply(builder), "valuesConfigurer returned null builder");
    if (updated != builder) {
      throw new IllegalArgumentException(
          "valuesConfigurer must return the supplied builder instance");
    }
    return validateValues(ValidateValuesRequest.of(source, updated.build()));
  }

  /**
   * Scaffolds a new Helm v2 chart (equivalent to {@code helm create} or {@code helm create
   * --starter}) in private scratch and returns both the packaged {@code .tgz} archive and text
   * files.
   *
   * @param request chart scaffold request
   * @return packaged archive and scaffolded chart files
   */
  CreateChartResult createChart(CreateChartRequest request);

  /**
   * Scaffolds a new Helm v2 chart with default metadata.
   *
   * @param name chart name
   * @return packaged archive and scaffolded chart files
   */
  default CreateChartResult createChart(String name) {
    return createChart(CreateChartRequest.of(name));
  }

  /**
   * Scaffolds a new Helm v2 chart with options configured via a lambda builder operator.
   *
   * @param name chart name
   * @param configurer create request builder operator that must return the supplied builder
   *     instance
   * @return packaged archive and scaffolded chart files
   */
  default CreateChartResult createChart(
      String name, UnaryOperator<CreateChartRequest.Builder> configurer) {
    Objects.requireNonNull(configurer, "configurer");
    CreateChartRequest.Builder builder = CreateChartRequest.builder(name);
    CreateChartRequest.Builder updated =
        Objects.requireNonNull(configurer.apply(builder), "configurer returned null builder");
    if (updated != builder) {
      throw new IllegalArgumentException("configurer must return the supplied builder instance");
    }
    return createChart(updated.build());
  }
}
