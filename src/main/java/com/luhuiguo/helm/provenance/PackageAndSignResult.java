// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.provenance;

import com.luhuiguo.helm.PackageResult;
import java.util.Objects;

/**
 * Combined result of packaging a local chart directory and signing it with OpenPGP.
 *
 * @param archive verified packaged {@code .tgz} archive
 * @param signature self-verified OpenPGP {@code .prov} signature receipt
 */
public record PackageAndSignResult(PackageResult archive, SignChartResult signature) {
  /** Validates required fields. */
  public PackageAndSignResult {
    Objects.requireNonNull(archive, "archive");
    Objects.requireNonNull(signature, "signature");
  }
}
