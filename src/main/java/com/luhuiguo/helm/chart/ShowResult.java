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
 */
public record ShowResult(
    ShowSection section,
    Optional<String> chartYaml,
    Optional<String> valuesYaml,
    Optional<ChartFile> readme,
    List<ChartFile> crds) {

  /** Validates fields and creates an immutable CRD list snapshot. */
  public ShowResult {
    Objects.requireNonNull(section, "section");
    Objects.requireNonNull(chartYaml, "chartYaml");
    Objects.requireNonNull(valuesYaml, "valuesYaml");
    Objects.requireNonNull(readme, "readme");
    crds = List.copyOf(Objects.requireNonNull(crds, "crds"));
  }

  @Override
  public String toString() {
    return "ShowResult[section="
        + section
        + ", hasChart="
        + chartYaml.isPresent()
        + ", hasValues="
        + valuesYaml.isPresent()
        + ", hasReadme="
        + readme.isPresent()
        + ", crds="
        + crds.size()
        + "]";
  }
}
