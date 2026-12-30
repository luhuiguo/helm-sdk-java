// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.chart;

import com.luhuiguo.helm.ChartFile;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Result of inspecting a Helm chart without template execution. Contents are redacted in {@link
 * #toString()}.
 *
 * @param section requested section
 * @param chartYaml normalized {@code Chart.yaml} text when requested
 * @param valuesYaml raw {@code values.yaml} text when requested and present
 * @param readme chart README file when requested and present
 * @param crds ordered CRD files when requested
 * @param metadata structured {@code Chart.yaml} metadata when {@code CHART} or {@code ALL} was
 *     requested
 */
public record ShowResult(
    ShowSection section,
    Optional<String> chartYaml,
    Optional<String> valuesYaml,
    Optional<ChartFile> readme,
    List<ChartFile> crds,
    Optional<ChartMetadata> metadata) {

  /**
   * Source-compatible constructor matching {@code 0.1.0} without structured metadata.
   *
   * @param section requested section
   * @param chartYaml normalized {@code Chart.yaml} text
   * @param valuesYaml raw {@code values.yaml} text
   * @param readme chart README file
   * @param crds ordered CRD files
   */
  public ShowResult(
      ShowSection section,
      Optional<String> chartYaml,
      Optional<String> valuesYaml,
      Optional<ChartFile> readme,
      List<ChartFile> crds) {
    this(section, chartYaml, valuesYaml, readme, crds, Optional.empty());
  }

  /** Validates fields and creates an immutable CRD list snapshot. */
  public ShowResult {
    Objects.requireNonNull(section, "section");
    Objects.requireNonNull(chartYaml, "chartYaml");
    Objects.requireNonNull(valuesYaml, "valuesYaml");
    Objects.requireNonNull(readme, "readme");
    crds = List.copyOf(Objects.requireNonNull(crds, "crds"));
    metadata = metadata == null ? Optional.empty() : metadata;
  }

  @Override
  public String toString() {
    return "ShowResult[section="
        + section
        + ", hasChart="
        + chartYaml.isPresent()
        + ", hasMetadata="
        + metadata.isPresent()
        + ", hasValues="
        + valuesYaml.isPresent()
        + ", hasReadme="
        + readme.isPresent()
        + ", crds="
        + crds.size()
        + "]";
  }
}
