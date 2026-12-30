// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.chart;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Structured representation of a Helm chart's {@code Chart.yaml} metadata returned alongside {@link
 * ShowResult#chartYaml()}.
 *
 * @param apiVersion chart API version (e.g., {@code v2})
 * @param name chart name
 * @param version chart SemVer version
 * @param appVersion optional application version
 * @param type optional chart type ({@code application} or {@code library})
 * @param description optional chart description
 * @param home optional project home URL
 * @param icon optional icon URL
 * @param kubeVersion optional Kubernetes version constraint
 * @param deprecated whether the chart is marked deprecated
 * @param keywords immutable list of chart keywords
 * @param sources immutable list of source URLs
 * @param annotations immutable map of {@code Chart.yaml} annotations
 * @param maintainers immutable list of chart maintainers
 * @param dependencies immutable list of declared chart dependencies
 */
public record ChartMetadata(
    String apiVersion,
    String name,
    String version,
    Optional<String> appVersion,
    Optional<String> type,
    Optional<String> description,
    Optional<String> home,
    Optional<String> icon,
    Optional<String> kubeVersion,
    boolean deprecated,
    List<String> keywords,
    List<String> sources,
    Map<String, String> annotations,
    List<ChartMaintainer> maintainers,
    List<ChartDependency> dependencies) {

  /** Validates fields and creates immutable snapshots of collections. */
  public ChartMetadata {
    apiVersion = apiVersion == null ? "" : apiVersion;
    Objects.requireNonNull(name, "name");
    Objects.requireNonNull(version, "version");
    appVersion = appVersion == null ? Optional.empty() : appVersion;
    type = type == null ? Optional.empty() : type;
    description = description == null ? Optional.empty() : description;
    home = home == null ? Optional.empty() : home;
    icon = icon == null ? Optional.empty() : icon;
    kubeVersion = kubeVersion == null ? Optional.empty() : kubeVersion;
    keywords = keywords == null ? List.of() : List.copyOf(keywords);
    sources = sources == null ? List.of() : List.copyOf(sources);
    annotations = annotations == null ? Map.of() : Map.copyOf(annotations);
    maintainers = maintainers == null ? List.of() : List.copyOf(maintainers);
    dependencies = dependencies == null ? List.of() : List.copyOf(dependencies);
  }
}
