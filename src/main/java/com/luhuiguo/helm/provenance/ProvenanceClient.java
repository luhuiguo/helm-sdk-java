// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.provenance;

import com.luhuiguo.helm.CancelToken;
import com.luhuiguo.helm.ChartSource;
import com.luhuiguo.helm.chart.PackageRequest;
import java.nio.file.Path;
import java.util.Objects;
import java.util.function.UnaryOperator;

/** OpenPGP chart provenance signing and cryptographic verification client. */
public interface ProvenanceClient {

  /**
   * Verifies a chart archive against a Helm {@code .prov} file and OpenPGP public key/keyring.
   *
   * @param request verification request
   * @return verified receipt
   */
  VerifyProvenanceResult verify(VerifyProvenanceRequest request);

  /**
   * Verifies chart provenance with cooperative cancellation support.
   *
   * @param request verification request
   * @param cancelToken optional cancellation token
   * @return verified receipt
   */
  VerifyProvenanceResult verify(VerifyProvenanceRequest request, CancelToken cancelToken);

  /**
   * Verifies a chart archive against a Helm {@code .prov} file and OpenPGP public key/keyring with
   * options configured via a lambda builder operator.
   *
   * @param chart archive chart source
   * @param expectedFileName portable chart filename expected in the signed {@code files:} map
   * @param configurer verification request builder operator that must return the supplied builder
   *     instance
   * @return verified receipt
   */
  default VerifyProvenanceResult verify(
      ChartSource chart,
      String expectedFileName,
      UnaryOperator<VerifyProvenanceRequest.Builder> configurer) {
    Objects.requireNonNull(configurer, "configurer");
    VerifyProvenanceRequest.Builder builder =
        VerifyProvenanceRequest.builder(chart, expectedFileName);
    VerifyProvenanceRequest.Builder updated =
        Objects.requireNonNull(configurer.apply(builder), "configurer returned null builder");
    if (updated != builder) {
      throw new IllegalArgumentException("configurer must return the supplied builder instance");
    }
    return verify(updated.build());
  }

  /**
   * Signs a chart archive using an OpenPGP private key (primary key or signing subkey) and
   * independently self-verifies the resulting {@code .prov} signature.
   *
   * @param request signing request
   * @return signed provenance result
   */
  SignChartResult sign(SignChartRequest request);

  /**
   * Signs a chart archive with cooperative cancellation support.
   *
   * @param request signing request
   * @param cancelToken optional cancellation token
   * @return signed provenance result
   */
  SignChartResult sign(SignChartRequest request, CancelToken cancelToken);

  /**
   * Signs a chart archive using an OpenPGP private key with options configured via a lambda builder
   * operator.
   *
   * @param chart archive chart source
   * @param expectedFileName portable chart filename to record in the provenance file
   * @param configurer signing request builder operator that must return the supplied builder
   *     instance
   * @return signed provenance result
   */
  default SignChartResult sign(
      ChartSource chart,
      String expectedFileName,
      UnaryOperator<SignChartRequest.Builder> configurer) {
    Objects.requireNonNull(configurer, "configurer");
    SignChartRequest.Builder builder = SignChartRequest.builder(chart, expectedFileName);
    SignChartRequest.Builder updated =
        Objects.requireNonNull(configurer.apply(builder), "configurer returned null builder");
    if (updated != builder) {
      throw new IllegalArgumentException("configurer must return the supplied builder instance");
    }
    return sign(updated.build());
  }

  /**
   * Packages an unpacked local chart directory into memory and immediately signs it with OpenPGP
   * (including post-sign self-verification) in one step without intermediate disk round-trips.
   *
   * @param request combined package-and-sign request
   * @return packaged archive and verified signature
   */
  PackageAndSignResult packageAndSign(PackageAndSignRequest request);

  /**
   * Packages and signs a local chart directory with cooperative cancellation support.
   *
   * @param request combined package-and-sign request
   * @param cancelToken optional cancellation token
   * @return packaged archive and verified signature
   */
  PackageAndSignResult packageAndSign(PackageAndSignRequest request, CancelToken cancelToken);

  /**
   * Packages an unpacked local chart directory into memory and immediately signs it with OpenPGP
   * using options configured via a lambda builder operator.
   *
   * @param packageRequest chart packaging parameters
   * @param configurer package-and-sign request builder operator that must return the supplied
   *     builder instance
   * @return packaged archive and verified signature
   */
  default PackageAndSignResult packageAndSign(
      PackageRequest packageRequest, UnaryOperator<PackageAndSignRequest.Builder> configurer) {
    Objects.requireNonNull(configurer, "configurer");
    PackageAndSignRequest.Builder builder = PackageAndSignRequest.builder(packageRequest);
    PackageAndSignRequest.Builder updated =
        Objects.requireNonNull(configurer.apply(builder), "configurer returned null builder");
    if (updated != builder) {
      throw new IllegalArgumentException("configurer must return the supplied builder instance");
    }
    return packageAndSign(updated.build());
  }

  /**
   * Packages an unpacked local chart directory with default packaging options and immediately signs
   * it with OpenPGP using options configured via a lambda builder operator.
   *
   * @param chartPath absolute host path to the unpacked chart directory
   * @param configurer package-and-sign request builder operator that must return the supplied
   *     builder instance
   * @return packaged archive and verified signature
   */
  default PackageAndSignResult packageAndSign(
      Path chartPath, UnaryOperator<PackageAndSignRequest.Builder> configurer) {
    return packageAndSign(PackageRequest.of(chartPath), configurer);
  }
}
