// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.provenance;

import com.luhuiguo.helm.CancelToken;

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
}
