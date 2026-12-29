// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.oci;

/** OCI chart registry client bound to an explicit {@link OciRegistryConnection}. */
public interface OciClient {

  /**
   * Lists tags available in the OCI chart repository.
   *
   * @param limit maximum tags to return (0 uses SDK default 6400)
   * @return tag list
   */
  OciTagListResult listTags(int limit);

  /**
   * Resolves an OCI chart manifest and Helm config without downloading the chart archive layer.
   *
   * @param request resolve request
   * @return verified OCI chart descriptor
   */
  OciChartDescriptor resolve(OciChartRequest request);

  /**
   * Pulls and verifies a chart archive (and any attached provenance layer) into memory.
   *
   * @param request pull request
   * @return verified chart archive and optional provenance bytes
   */
  PullOciChartResult pull(OciChartRequest request);

  /**
   * Publishes a chart archive (and optional provenance layer) to the OCI repository.
   *
   * @param request push request
   * @return publication receipt
   */
  PushOciChartResult push(PushOciChartRequest request);

  /**
   * Pulls a chart archive (and its attached provenance layer) from OCI and cryptographically
   * verifies it against an OpenPGP public key/keyring in one step.
   *
   * @param request pull-and-verify request
   * @return pulled OCI chart and provenance verification receipt
   */
  VerifiedOciChartResult pullAndVerify(PullAndVerifyOciChartRequest request);

  /**
   * Pulls a generic OCI 1.1 artifact payload (such as an SBOM or attestation) from the repository.
   *
   * @param request pull artifact request
   * @return verified artifact payload and metadata
   */
  PullOciArtifactResult pullArtifact(PullOciArtifactRequest request);

  /**
   * Pushes a generic OCI 1.1 artifact payload (such as an SBOM or attestation) to the repository.
   *
   * @param request push artifact request
   * @return publication receipt
   */
  PushOciArtifactResult pushArtifact(PushOciArtifactRequest request);
}
