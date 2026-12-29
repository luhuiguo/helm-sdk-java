// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.chart;

import java.util.Objects;

/**
 * A rendered Helm hook manifest produced by {@link ChartClient#template(TemplateRequest)}.
 *
 * @param name hook resource name
 * @param path chart-relative template path
 * @param manifest rendered hook YAML (redacted in {@link #toString()})
 */
public record TemplateHook(String name, String path, String manifest) {
  /** Validates required fields. */
  public TemplateHook {
    Objects.requireNonNull(name, "name");
    Objects.requireNonNull(path, "path");
    Objects.requireNonNull(manifest, "manifest");
  }

  @Override
  public String toString() {
    return "TemplateHook[name=" + name + ", path=" + path + ", manifest=<redacted>]";
  }
}
