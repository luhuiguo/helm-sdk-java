// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.oci;

import com.luhuiguo.helm.CancelToken;
import com.luhuiguo.helm.ChartSource;
import java.util.Objects;
import java.util.function.UnaryOperator;

/** OCI chart and artifact registry client bound to an explicit {@link OciRegistryConnection}. */
public interface OciClient {

  /**
   * Lists tags available in the OCI chart repository.
   *
   * @param limit maximum tags to return (0 uses SDK default 6400)
   * @return tag list
   */
  OciTagListResult listTags(int limit);

  /**
   * Lists tags available in the OCI chart repository with cooperative cancellation.
   *
   * @param limit maximum tags to return (0 uses SDK default 6400)
   * @param cancelToken optional cooperative cancellation token
   * @return tag list
   */
  OciTagListResult listTags(int limit, CancelToken cancelToken);

  /**
   * Lists tags available in the OCI chart repository using the SDK default limit.
   *
   * @return tag list
   */
  default OciTagListResult listTags() {
    return listTags(0);
  }

  /**
   * Resolves an OCI chart manifest and Helm config without downloading the chart archive layer.
   *
   * @param request resolve request
   * @return verified OCI chart descriptor
   */
  OciChartDescriptor resolve(OciChartRequest request);

  /**
   * Resolves an OCI chart manifest and Helm config with cooperative cancellation.
   *
   * @param request resolve request
   * @param cancelToken optional cooperative cancellation token
   * @return verified OCI chart descriptor
   */
  OciChartDescriptor resolve(OciChartRequest request, CancelToken cancelToken);

  /**
   * Resolves an OCI chart manifest and Helm config with default options.
   *
   * @param selector tag, version constraint, or digest selector
   * @return verified OCI chart descriptor
   */
  default OciChartDescriptor resolve(OciChartSelector selector) {
    return resolve(OciChartRequest.of(selector));
  }

  /**
   * Resolves an OCI chart manifest and Helm config with options configured via a lambda builder
   * operator.
   *
   * @param selector tag, version constraint, or digest selector
   * @param configurer OCI chart request builder operator that must return the supplied builder
   *     instance
   * @return verified OCI chart descriptor
   */
  default OciChartDescriptor resolve(
      OciChartSelector selector, UnaryOperator<OciChartRequest.Builder> configurer) {
    Objects.requireNonNull(configurer, "configurer");
    OciChartRequest.Builder builder = OciChartRequest.builder(selector);
    OciChartRequest.Builder updated =
        Objects.requireNonNull(configurer.apply(builder), "configurer returned null builder");
    if (updated != builder) {
      throw new IllegalArgumentException("configurer must return the supplied builder instance");
    }
    return resolve(updated.build());
  }

  /**
   * Pulls and verifies a chart archive (and any attached provenance layer) into memory.
   *
   * @param request pull request
   * @return verified chart archive and optional provenance bytes
   */
  PullOciChartResult pull(OciChartRequest request);

  /**
   * Pulls and verifies a chart archive (and any attached provenance layer) into memory with
   * cooperative cancellation.
   *
   * @param request pull request
   * @param cancelToken optional cooperative cancellation token
   * @return verified chart archive and optional provenance bytes
   */
  PullOciChartResult pull(OciChartRequest request, CancelToken cancelToken);

  /**
   * Pulls and verifies a chart archive (and any attached provenance layer) into memory with default
   * options.
   *
   * @param selector tag, version constraint, or digest selector
   * @return verified chart archive and optional provenance bytes
   */
  default PullOciChartResult pull(OciChartSelector selector) {
    return pull(OciChartRequest.of(selector));
  }

  /**
   * Pulls and verifies a chart archive into memory with options configured via a lambda builder
   * operator.
   *
   * @param selector tag, version constraint, or digest selector
   * @param configurer OCI chart request builder operator that must return the supplied builder
   *     instance
   * @return verified chart archive and optional provenance bytes
   */
  default PullOciChartResult pull(
      OciChartSelector selector, UnaryOperator<OciChartRequest.Builder> configurer) {
    Objects.requireNonNull(configurer, "configurer");
    OciChartRequest.Builder builder = OciChartRequest.builder(selector);
    OciChartRequest.Builder updated =
        Objects.requireNonNull(configurer.apply(builder), "configurer returned null builder");
    if (updated != builder) {
      throw new IllegalArgumentException("configurer must return the supplied builder instance");
    }
    return pull(updated.build());
  }

  /**
   * Publishes a chart archive (and optional provenance layer) to the OCI repository.
   *
   * @param request push request
   * @return publication receipt
   */
  PushOciChartResult push(PushOciChartRequest request);

  /**
   * Publishes a chart archive (and optional provenance layer) to the OCI repository with
   * cooperative cancellation.
   *
   * @param request push request
   * @param cancelToken optional cooperative cancellation token
   * @return publication receipt
   */
  PushOciChartResult push(PushOciChartRequest request, CancelToken cancelToken);

  /**
   * Publishes a chart archive to the OCI repository using default options (tag derived from {@code
   * Chart.yaml} version, create-only).
   *
   * @param chart archive chart source
   * @return publication receipt
   */
  default PushOciChartResult push(ChartSource chart) {
    return push(PushOciChartRequest.builder(chart).build());
  }

  /**
   * Publishes a chart archive to the OCI repository with options configured via a lambda builder
   * operator.
   *
   * @param chart archive chart source
   * @param configurer push request builder operator that must return the supplied builder instance
   * @return publication receipt
   */
  default PushOciChartResult push(
      ChartSource chart, UnaryOperator<PushOciChartRequest.Builder> configurer) {
    Objects.requireNonNull(configurer, "configurer");
    PushOciChartRequest.Builder builder = PushOciChartRequest.builder(chart);
    PushOciChartRequest.Builder updated =
        Objects.requireNonNull(configurer.apply(builder), "configurer returned null builder");
    if (updated != builder) {
      throw new IllegalArgumentException("configurer must return the supplied builder instance");
    }
    return push(updated.build());
  }

  /**
   * Pulls a chart archive (and its attached provenance layer) from OCI and cryptographically
   * verifies it against an OpenPGP public key/keyring in one step.
   *
   * @param request pull-and-verify request
   * @return pulled OCI chart and provenance verification receipt
   */
  VerifiedOciChartResult pullAndVerify(PullAndVerifyOciChartRequest request);

  /**
   * Pulls and verifies an OCI chart with cooperative cancellation.
   *
   * @param request pull-and-verify request
   * @param cancelToken optional cooperative cancellation token
   * @return pulled OCI chart and provenance verification receipt
   */
  VerifiedOciChartResult pullAndVerify(
      PullAndVerifyOciChartRequest request, CancelToken cancelToken);

  /**
   * Pulls and cryptographically verifies an OCI chart with verification options configured via a
   * lambda builder operator.
   *
   * @param chartRequest OCI chart pull parameters
   * @param configurer pull-and-verify builder operator that must return the supplied builder
   *     instance
   * @return pulled OCI chart and provenance verification receipt
   */
  default VerifiedOciChartResult pullAndVerify(
      OciChartRequest chartRequest,
      UnaryOperator<PullAndVerifyOciChartRequest.Builder> configurer) {
    Objects.requireNonNull(configurer, "configurer");
    PullAndVerifyOciChartRequest.Builder builder =
        PullAndVerifyOciChartRequest.builder(chartRequest);
    PullAndVerifyOciChartRequest.Builder updated =
        Objects.requireNonNull(configurer.apply(builder), "configurer returned null builder");
    if (updated != builder) {
      throw new IllegalArgumentException("configurer must return the supplied builder instance");
    }
    return pullAndVerify(updated.build());
  }

  /**
   * Pulls a generic OCI 1.1 artifact payload (such as an SBOM or attestation) from the repository.
   *
   * @param request pull artifact request
   * @return verified artifact payload and metadata
   */
  PullOciArtifactResult pullArtifact(PullOciArtifactRequest request);

  /**
   * Pulls a generic OCI 1.1 artifact payload with cooperative cancellation.
   *
   * @param request pull artifact request
   * @param cancelToken optional cooperative cancellation token
   * @return verified artifact payload and metadata
   */
  PullOciArtifactResult pullArtifact(PullOciArtifactRequest request, CancelToken cancelToken);

  /**
   * Pulls a generic OCI 1.1 artifact payload by tag or digest with default options.
   *
   * @param reference tag or {@code sha256:...} digest
   * @return verified artifact payload and metadata
   */
  default PullOciArtifactResult pullArtifact(String reference) {
    return pullArtifact(PullOciArtifactRequest.of(reference));
  }

  /**
   * Pulls a generic OCI 1.1 artifact payload with options configured via a lambda builder operator.
   *
   * @param reference tag or {@code sha256:...} digest
   * @param configurer pull artifact request builder operator that must return the supplied builder
   *     instance
   * @return verified artifact payload and metadata
   */
  default PullOciArtifactResult pullArtifact(
      String reference, UnaryOperator<PullOciArtifactRequest.Builder> configurer) {
    Objects.requireNonNull(configurer, "configurer");
    PullOciArtifactRequest.Builder builder = PullOciArtifactRequest.builder(reference);
    PullOciArtifactRequest.Builder updated =
        Objects.requireNonNull(configurer.apply(builder), "configurer returned null builder");
    if (updated != builder) {
      throw new IllegalArgumentException("configurer must return the supplied builder instance");
    }
    return pullArtifact(updated.build());
  }

  /**
   * Pushes a generic OCI 1.1 artifact payload (such as an SBOM or attestation) to the repository.
   *
   * @param request push artifact request
   * @return publication receipt
   */
  PushOciArtifactResult pushArtifact(PushOciArtifactRequest request);

  /**
   * Pushes a generic OCI 1.1 artifact payload with cooperative cancellation.
   *
   * @param request push artifact request
   * @param cancelToken optional cooperative cancellation token
   * @return publication receipt
   */
  PushOciArtifactResult pushArtifact(PushOciArtifactRequest request, CancelToken cancelToken);

  /**
   * Pushes a tagged generic OCI 1.1 artifact payload with default options.
   *
   * @param tag target OCI tag
   * @param artifactType OCI 1.1 {@code artifactType}
   * @param payload artifact payload bytes
   * @return publication receipt
   */
  default PushOciArtifactResult pushArtifact(String tag, String artifactType, byte[] payload) {
    return pushArtifact(PushOciArtifactRequest.builder(tag, artifactType, payload).build());
  }

  /**
   * Pushes a tagged generic OCI 1.1 artifact payload with options configured via a lambda builder
   * operator.
   *
   * @param tag target OCI tag
   * @param artifactType OCI 1.1 {@code artifactType}
   * @param payload artifact payload bytes
   * @param configurer push artifact request builder operator that must return the supplied builder
   *     instance
   * @return publication receipt
   */
  default PushOciArtifactResult pushArtifact(
      String tag,
      String artifactType,
      byte[] payload,
      UnaryOperator<PushOciArtifactRequest.Builder> configurer) {
    Objects.requireNonNull(configurer, "configurer");
    PushOciArtifactRequest.Builder builder =
        PushOciArtifactRequest.builder(tag, artifactType, payload);
    PushOciArtifactRequest.Builder updated =
        Objects.requireNonNull(configurer.apply(builder), "configurer returned null builder");
    if (updated != builder) {
      throw new IllegalArgumentException("configurer must return the supplied builder instance");
    }
    return pushArtifact(updated.build());
  }

  /**
   * Lists OCI 1.1 referrers (such as SBOMs, signatures, or attestations) attached to a subject
   * manifest digest, supporting both the OCI 1.1 Referrers API and automatic tag-schema fallback.
   *
   * @param request referrers query request
   * @return referrer descriptor list
   */
  OciReferrerListResult listReferrers(ListOciReferrersRequest request);

  /**
   * Lists OCI 1.1 referrers attached to a subject manifest digest with cooperative cancellation.
   *
   * @param request referrers query request
   * @param cancelToken optional cooperative cancellation token
   * @return referrer descriptor list
   */
  OciReferrerListResult listReferrers(ListOciReferrersRequest request, CancelToken cancelToken);

  /**
   * Lists all OCI 1.1 referrers attached to a subject manifest digest.
   *
   * @param subjectDigest canonical subject manifest digest (e.g., {@code sha256:...})
   * @return referrer descriptor list
   */
  default OciReferrerListResult listReferrers(String subjectDigest) {
    return listReferrers(ListOciReferrersRequest.of(subjectDigest));
  }

  /**
   * Lists OCI 1.1 referrers attached to a subject manifest digest with options configured via a
   * lambda builder operator.
   *
   * @param subjectDigest canonical subject manifest digest (e.g., {@code sha256:...})
   * @param configurer referrers request builder operator that must return the supplied builder
   *     instance
   * @return referrer descriptor list
   */
  default OciReferrerListResult listReferrers(
      String subjectDigest, UnaryOperator<ListOciReferrersRequest.Builder> configurer) {
    Objects.requireNonNull(configurer, "configurer");
    ListOciReferrersRequest.Builder builder = ListOciReferrersRequest.builder(subjectDigest);
    ListOciReferrersRequest.Builder updated =
        Objects.requireNonNull(configurer.apply(builder), "configurer returned null builder");
    if (updated != builder) {
      throw new IllegalArgumentException("configurer must return the supplied builder instance");
    }
    return listReferrers(updated.build());
  }
}
