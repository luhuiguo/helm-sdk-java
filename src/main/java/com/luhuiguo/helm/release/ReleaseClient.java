// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.release;

import com.luhuiguo.helm.CancelToken;
import com.luhuiguo.helm.ChartSource;
import java.util.Objects;
import java.util.function.UnaryOperator;

/**
 * Cluster-bound Helm release client exposing stored reads, live observation, general-purpose
 * lifecycle mutations (with optional {@link GuardrailPolicy}), read-only previews, and plan-pinned
 * Server-Side Apply upgrades.
 */
public interface ReleaseClient {

  /**
   * Lists Helm releases with filtering, deterministic sorting, and pagination.
   *
   * @param request list request
   * @return release page
   */
  ReleasePage list(ListReleasesRequest request);

  /**
   * Lists Helm releases with cooperative cancellation support.
   *
   * @param request list request
   * @param cancelToken optional cancellation token
   * @return release page
   */
  ReleasePage list(ListReleasesRequest request, CancelToken cancelToken);

  /**
   * Lists Helm releases in a single namespace using default filters and sort order.
   *
   * @param namespace target namespace
   * @return release page
   */
  default ReleasePage listInNamespace(String namespace) {
    return list(ListReleasesRequest.inNamespace(namespace).build());
  }

  /**
   * Lists Helm releases in a single namespace with filters and pagination configured via a lambda
   * builder operator.
   *
   * @param namespace target namespace
   * @param configurer list request builder operator that must return the supplied builder instance
   * @return release page
   */
  default ReleasePage listInNamespace(
      String namespace, UnaryOperator<ListReleasesRequest.Builder> configurer) {
    Objects.requireNonNull(configurer, "configurer");
    ListReleasesRequest.Builder builder = ListReleasesRequest.inNamespace(namespace);
    ListReleasesRequest.Builder updated =
        Objects.requireNonNull(configurer.apply(builder), "configurer returned null builder");
    if (updated != builder) {
      throw new IllegalArgumentException("configurer must return the supplied builder instance");
    }
    return list(updated.build());
  }

  /**
   * Lists Helm releases across all namespaces using default filters and sort order.
   *
   * @return release page
   */
  default ReleasePage listAllNamespaces() {
    return list(ListReleasesRequest.allNamespaces().build());
  }

  /**
   * Lists Helm releases across all namespaces with filters and pagination configured via a lambda
   * builder operator.
   *
   * @param configurer list request builder operator that must return the supplied builder instance
   * @return release page
   */
  default ReleasePage listAllNamespaces(UnaryOperator<ListReleasesRequest.Builder> configurer) {
    Objects.requireNonNull(configurer, "configurer");
    ListReleasesRequest.Builder builder = ListReleasesRequest.allNamespaces();
    ListReleasesRequest.Builder updated =
        Objects.requireNonNull(configurer.apply(builder), "configurer returned null builder");
    if (updated != builder) {
      throw new IllegalArgumentException("configurer must return the supplied builder instance");
    }
    return list(updated.build());
  }

  /**
   * Reads revision history for a release (newest first).
   *
   * @param request history request
   * @return release history page
   */
  ReleasePage history(HistoryRequest request);

  /**
   * Reads revision history with cooperative cancellation support.
   *
   * @param request history request
   * @param cancelToken optional cancellation token
   * @return release history page
   */
  ReleasePage history(HistoryRequest request, CancelToken cancelToken);

  /**
   * Reads revision history for a release with default revision cap (newest first).
   *
   * @param release target release reference
   * @return release history page
   */
  default ReleasePage history(ReleaseRef release) {
    return history(HistoryRequest.of(release));
  }

  /**
   * Reads stored release metadata.
   *
   * @param request get request
   * @return release metadata
   */
  ReleaseMetadataResult get(GetReleaseRequest request);

  /**
   * Reads stored release metadata with cooperative cancellation support.
   *
   * @param request get request
   * @param cancelToken optional cancellation token
   * @return release metadata
   */
  ReleaseMetadataResult get(GetReleaseRequest request, CancelToken cancelToken);

  /**
   * Reads stored metadata for the latest revision of a release.
   *
   * @param release target release reference
   * @return release metadata
   */
  default ReleaseMetadataResult get(ReleaseRef release) {
    return get(GetReleaseRequest.latest(release));
  }

  /**
   * Reads lightweight release metadata via official Helm {@code action.GetMetadata} ({@code helm
   * get metadata}), including {@code Chart.yaml} annotations, storage labels, and chart
   * dependencies.
   *
   * @param request get request
   * @return lightweight release metadata
   */
  ReleaseMetadataInfo getMetadata(GetReleaseRequest request);

  /**
   * Reads lightweight release metadata with cooperative cancellation support.
   *
   * @param request get request
   * @param cancelToken optional cancellation token
   * @return lightweight release metadata
   */
  ReleaseMetadataInfo getMetadata(GetReleaseRequest request, CancelToken cancelToken);

  /**
   * Reads lightweight metadata for the latest revision of a release.
   *
   * @param release target release reference
   * @return lightweight release metadata
   */
  default ReleaseMetadataInfo getMetadata(ReleaseRef release) {
    return getMetadata(GetReleaseRequest.latest(release));
  }

  /**
   * Reads stored supplied or computed values for a release revision.
   *
   * @param request values request
   * @return release values
   */
  ReleaseValuesResult getValues(GetReleaseValuesRequest request);

  /**
   * Reads stored release values with cooperative cancellation support.
   *
   * @param request values request
   * @param cancelToken optional cancellation token
   * @return release values
   */
  ReleaseValuesResult getValues(GetReleaseValuesRequest request, CancelToken cancelToken);

  /**
   * Reads stored supplied or computed values for the latest revision of a release.
   *
   * @param release target release reference
   * @param mode {@link ReleaseValuesMode#SUPPLIED} or {@link ReleaseValuesMode#COMPUTED}
   * @return release values
   */
  default ReleaseValuesResult getValues(ReleaseRef release, ReleaseValuesMode mode) {
    return getValues(GetReleaseValuesRequest.latest(release, mode));
  }

  /**
   * Reads stored manifest, notes, or hooks for a release revision.
   *
   * @param request content request
   * @return release content
   */
  ReleaseContentResult getContent(GetReleaseContentRequest request);

  /**
   * Reads stored release content with cooperative cancellation support.
   *
   * @param request content request
   * @param cancelToken optional cancellation token
   * @return release content
   */
  ReleaseContentResult getContent(GetReleaseContentRequest request, CancelToken cancelToken);

  /**
   * Reads stored manifest, notes, or hooks for the latest revision of a release.
   *
   * @param release target release reference
   * @param section content section to retrieve
   * @return release content
   */
  default ReleaseContentResult getContent(ReleaseRef release, ReleaseContentSection section) {
    return getContent(GetReleaseContentRequest.latest(release, section));
  }

  /**
   * Reads release metadata and live cluster presence for declared manifest resources.
   *
   * @param request status request
   * @return status and presence observations
   */
  ReleaseStatusResult status(GetReleaseRequest request);

  /**
   * Reads release status with cooperative cancellation support.
   *
   * @param request status request
   * @param cancelToken optional cancellation token
   * @return status and presence observations
   */
  ReleaseStatusResult status(GetReleaseRequest request, CancelToken cancelToken);

  /**
   * Reads release metadata and live cluster presence for the latest revision of a release.
   *
   * @param release target release reference
   * @return status and presence observations
   */
  default ReleaseStatusResult status(ReleaseRef release) {
    return status(GetReleaseRequest.latest(release));
  }

  /**
   * Reads full-workload readiness (via Helm v4 {@code kstatus}) and detailed {@code apps/v1}
   * Deployment readiness observations for a release.
   *
   * @param request readiness request
   * @return full-workload and Deployment readiness assessment
   */
  ReleaseReadinessResult readiness(GetReleaseRequest request);

  /**
   * Reads full-workload readiness (via Helm v4 {@code kstatus}) and Deployment detail observations
   * with cooperative cancellation support.
   *
   * @param request readiness request
   * @param cancelToken optional cancellation token
   * @return readiness assessment
   */
  ReleaseReadinessResult readiness(GetReleaseRequest request, CancelToken cancelToken);

  /**
   * Reads full-workload readiness (via Helm v4 {@code kstatus}) and Deployment detail observations
   * for the latest revision of a release.
   *
   * @param release target release reference
   * @return full-workload and Deployment readiness assessment
   */
  default ReleaseReadinessResult readiness(ReleaseRef release) {
    return readiness(GetReleaseRequest.latest(release));
  }

  /**
   * Computes a structured resource diff between two stored historical revisions of a release.
   *
   * @param request revision diff request
   * @return structured diff across chart, values, and manifests
   */
  DiffReleaseRevisionsResult diffRevisions(DiffReleaseRevisionsRequest request);

  /**
   * Computes a structured revision diff with cooperative cancellation support.
   *
   * @param request revision diff request
   * @param cancelToken optional cancellation token
   * @return structured diff across chart, values, and manifests
   */
  DiffReleaseRevisionsResult diffRevisions(
      DiffReleaseRevisionsRequest request, CancelToken cancelToken);

  /**
   * Computes a structured resource diff between two stored historical revisions of a release
   * (without per-resource YAML projections).
   *
   * @param release target release reference
   * @param fromRevision base historical revision ({@code >= 1})
   * @param toRevision target revision ({@code 0} compares against the latest revision)
   * @return structured diff across chart, values, and manifests
   */
  default DiffReleaseRevisionsResult diffRevisions(
      ReleaseRef release, int fromRevision, int toRevision) {
    return diffRevisions(DiffReleaseRevisionsRequest.of(release, fromRevision, toRevision));
  }

  /**
   * Installs a Helm chart into the bound cluster.
   *
   * @param request install request
   * @return install receipt
   */
  InstallResult install(InstallRequest request);

  /**
   * Installs a Helm chart with cooperative cancellation support.
   *
   * @param request install request
   * @param cancelToken optional cancellation token
   * @return install receipt
   */
  InstallResult install(InstallRequest request, CancelToken cancelToken);

  /**
   * Installs a Helm chart into the bound cluster with default options.
   *
   * @param release target namespace and release name
   * @param chart chart source
   * @return install receipt
   */
  default InstallResult install(ReleaseRef release, ChartSource chart) {
    return install(InstallRequest.builder(release, chart).build());
  }

  /**
   * Installs a Helm chart into the bound cluster with options configured via a lambda builder
   * operator.
   *
   * @param release target namespace and release name
   * @param chart chart source
   * @param configurer install request builder operator that must return the supplied builder
   *     instance
   * @return install receipt
   */
  default InstallResult install(
      ReleaseRef release, ChartSource chart, UnaryOperator<InstallRequest.Builder> configurer) {
    Objects.requireNonNull(configurer, "configurer");
    InstallRequest.Builder builder = InstallRequest.builder(release, chart);
    InstallRequest.Builder updated =
        Objects.requireNonNull(configurer.apply(builder), "configurer returned null builder");
    if (updated != builder) {
      throw new IllegalArgumentException("configurer must return the supplied builder instance");
    }
    return install(updated.build());
  }

  /**
   * Upgrades an existing Helm release (or installs if missing when configured).
   *
   * @param request upgrade request
   * @return upgrade receipt
   */
  UpgradeResult upgrade(UpgradeRequest request);

  /**
   * Upgrades a Helm release with cooperative cancellation support.
   *
   * @param request upgrade request
   * @param cancelToken optional cancellation token
   * @return upgrade receipt
   */
  UpgradeResult upgrade(UpgradeRequest request, CancelToken cancelToken);

  /**
   * Upgrades an existing Helm release with default options.
   *
   * @param release target release reference
   * @param chart target chart source
   * @return upgrade receipt
   */
  default UpgradeResult upgrade(ReleaseRef release, ChartSource chart) {
    return upgrade(UpgradeRequest.builder(release, chart).build());
  }

  /**
   * Upgrades an existing Helm release (or installs if missing when configured) with options
   * configured via a lambda builder operator.
   *
   * @param release target release reference
   * @param chart target chart source
   * @param configurer upgrade request builder operator that must return the supplied builder
   *     instance
   * @return upgrade receipt
   */
  default UpgradeResult upgrade(
      ReleaseRef release, ChartSource chart, UnaryOperator<UpgradeRequest.Builder> configurer) {
    Objects.requireNonNull(configurer, "configurer");
    UpgradeRequest.Builder builder = UpgradeRequest.builder(release, chart);
    UpgradeRequest.Builder updated =
        Objects.requireNonNull(configurer.apply(builder), "configurer returned null builder");
    if (updated != builder) {
      throw new IllegalArgumentException("configurer must return the supplied builder instance");
    }
    return upgrade(updated.build());
  }

  /**
   * Rolls back a Helm release to a prior revision.
   *
   * @param request rollback request
   * @return rollback receipt
   */
  RollbackResult rollback(RollbackRequest request);

  /**
   * Rolls back a Helm release with cooperative cancellation support.
   *
   * @param request rollback request
   * @param cancelToken optional cancellation token
   * @return rollback receipt
   */
  RollbackResult rollback(RollbackRequest request, CancelToken cancelToken);

  /**
   * Rolls back a Helm release to a prior revision with default options ({@code targetRevision=0}
   * rolls back to the previous revision).
   *
   * @param release target release reference
   * @param targetRevision historical revision number (0 for previous)
   * @return rollback receipt
   */
  default RollbackResult rollback(ReleaseRef release, int targetRevision) {
    return rollback(RollbackRequest.builder(release, targetRevision).build());
  }

  /**
   * Rolls back a Helm release to a prior revision with options configured via a lambda builder
   * operator.
   *
   * @param release target release reference
   * @param targetRevision historical revision number (0 for previous)
   * @param configurer rollback request builder operator that must return the supplied builder
   *     instance
   * @return rollback receipt
   */
  default RollbackResult rollback(
      ReleaseRef release, int targetRevision, UnaryOperator<RollbackRequest.Builder> configurer) {
    Objects.requireNonNull(configurer, "configurer");
    RollbackRequest.Builder builder = RollbackRequest.builder(release, targetRevision);
    RollbackRequest.Builder updated =
        Objects.requireNonNull(configurer.apply(builder), "configurer returned null builder");
    if (updated != builder) {
      throw new IllegalArgumentException("configurer must return the supplied builder instance");
    }
    return rollback(updated.build());
  }

  /**
   * Uninstalls a Helm release from the bound cluster.
   *
   * @param request uninstall request
   * @return uninstall receipt
   */
  UninstallResult uninstall(UninstallRequest request);

  /**
   * Uninstalls a Helm release with cooperative cancellation support.
   *
   * @param request uninstall request
   * @param cancelToken optional cancellation token
   * @return uninstall receipt
   */
  UninstallResult uninstall(UninstallRequest request, CancelToken cancelToken);

  /**
   * Uninstalls a Helm release from the bound cluster with default options.
   *
   * @param release target release reference
   * @return uninstall receipt
   */
  default UninstallResult uninstall(ReleaseRef release) {
    return uninstall(UninstallRequest.builder(release).build());
  }

  /**
   * Uninstalls a Helm release from the bound cluster with options configured via a lambda builder
   * operator.
   *
   * @param release target release reference
   * @param configurer uninstall request builder operator that must return the supplied builder
   *     instance
   * @return uninstall receipt
   */
  default UninstallResult uninstall(
      ReleaseRef release, UnaryOperator<UninstallRequest.Builder> configurer) {
    Objects.requireNonNull(configurer, "configurer");
    UninstallRequest.Builder builder = UninstallRequest.builder(release);
    UninstallRequest.Builder updated =
        Objects.requireNonNull(configurer.apply(builder), "configurer returned null builder");
    if (updated != builder) {
      throw new IllegalArgumentException("configurer must return the supplied builder instance");
    }
    return uninstall(updated.build());
  }

  /**
   * Executes stored Helm release test hooks ({@code helm test}).
   *
   * @param request test request
   * @return test outcome and optional Pod logs
   */
  ReleaseTestResult test(ReleaseTestRequest request);

  /**
   * Executes release test hooks with cooperative cancellation support.
   *
   * @param request test request
   * @param cancelToken optional cancellation token
   * @return test outcome and optional Pod logs
   */
  ReleaseTestResult test(ReleaseTestRequest request, CancelToken cancelToken);

  /**
   * Executes stored Helm release test hooks ({@code helm test}) with default options.
   *
   * @param release target release reference
   * @return test outcome and optional Pod logs
   */
  default ReleaseTestResult test(ReleaseRef release) {
    return test(ReleaseTestRequest.builder(release).build());
  }

  /**
   * Executes stored Helm release test hooks with options configured via a lambda builder operator.
   *
   * @param release target release reference
   * @param configurer test request builder operator that must return the supplied builder instance
   * @return test outcome and optional Pod logs
   */
  default ReleaseTestResult test(
      ReleaseRef release, UnaryOperator<ReleaseTestRequest.Builder> configurer) {
    Objects.requireNonNull(configurer, "configurer");
    ReleaseTestRequest.Builder builder = ReleaseTestRequest.builder(release);
    ReleaseTestRequest.Builder updated =
        Objects.requireNonNull(configurer.apply(builder), "configurer returned null builder");
    if (updated != builder) {
      throw new IllegalArgumentException("configurer must return the supplied builder instance");
    }
    return test(updated.build());
  }

  /**
   * Previews an install without writing persistent release state.
   *
   * @param request install preview request
   * @return preview result
   */
  PreviewResult previewInstall(InstallPreviewRequest request);

  /**
   * Previews an install with cooperative cancellation support.
   *
   * @param request install preview request
   * @param cancelToken optional cancellation token
   * @return preview result
   */
  PreviewResult previewInstall(InstallPreviewRequest request, CancelToken cancelToken);

  /**
   * Previews an install with default options without writing persistent release state.
   *
   * @param release target release reference
   * @param chart chart source
   * @return preview result
   */
  default PreviewResult previewInstall(ReleaseRef release, ChartSource chart) {
    return previewInstall(InstallPreviewRequest.builder(release, chart).build());
  }

  /**
   * Previews an install with options configured via a lambda builder operator.
   *
   * @param release target release reference
   * @param chart chart source
   * @param configurer install preview builder operator that must return the supplied builder
   *     instance
   * @return preview result
   */
  default PreviewResult previewInstall(
      ReleaseRef release,
      ChartSource chart,
      UnaryOperator<InstallPreviewRequest.Builder> configurer) {
    Objects.requireNonNull(configurer, "configurer");
    InstallPreviewRequest.Builder builder = InstallPreviewRequest.builder(release, chart);
    InstallPreviewRequest.Builder updated =
        Objects.requireNonNull(configurer.apply(builder), "configurer returned null builder");
    if (updated != builder) {
      throw new IllegalArgumentException("configurer must return the supplied builder instance");
    }
    return previewInstall(updated.build());
  }

  /**
   * Previews an upgrade diff against the deployed release without writing state.
   *
   * @param request upgrade preview request
   * @return preview result
   */
  PreviewResult previewUpgrade(UpgradePreviewRequest request);

  /**
   * Previews an upgrade with cooperative cancellation support.
   *
   * @param request upgrade preview request
   * @param cancelToken optional cancellation token
   * @return preview result
   */
  PreviewResult previewUpgrade(UpgradePreviewRequest request, CancelToken cancelToken);

  /**
   * Previews an upgrade diff against the deployed release with default options.
   *
   * @param release target release reference
   * @param chart target chart source
   * @return preview result
   */
  default PreviewResult previewUpgrade(ReleaseRef release, ChartSource chart) {
    return previewUpgrade(UpgradePreviewRequest.builder(release, chart).build());
  }

  /**
   * Previews an upgrade diff against the deployed release with options configured via a lambda
   * builder operator.
   *
   * @param release target release reference
   * @param chart target chart source
   * @param configurer upgrade preview builder operator that must return the supplied builder
   *     instance
   * @return preview result
   */
  default PreviewResult previewUpgrade(
      ReleaseRef release,
      ChartSource chart,
      UnaryOperator<UpgradePreviewRequest.Builder> configurer) {
    Objects.requireNonNull(configurer, "configurer");
    UpgradePreviewRequest.Builder builder = UpgradePreviewRequest.builder(release, chart);
    UpgradePreviewRequest.Builder updated =
        Objects.requireNonNull(configurer.apply(builder), "configurer returned null builder");
    if (updated != builder) {
      throw new IllegalArgumentException("configurer must return the supplied builder instance");
    }
    return previewUpgrade(updated.build());
  }

  /**
   * Previews a rollback diff without writing state.
   *
   * @param request rollback preview request
   * @return preview result
   */
  PreviewResult previewRollback(RollbackPreviewRequest request);

  /**
   * Previews a rollback with cooperative cancellation support.
   *
   * @param request rollback preview request
   * @param cancelToken optional cancellation token
   * @return preview result
   */
  PreviewResult previewRollback(RollbackPreviewRequest request, CancelToken cancelToken);

  /**
   * Previews a rollback diff without guardrails or state mutation.
   *
   * @param release target release reference
   * @param targetRevision historical revision number (0 for previous)
   * @return preview result
   */
  default PreviewResult previewRollback(ReleaseRef release, int targetRevision) {
    return previewRollback(RollbackPreviewRequest.of(release, targetRevision));
  }

  /**
   * Previews resources scheduled for deletion by an uninstall without mutating state.
   *
   * @param request uninstall preview request
   * @return preview result
   */
  PreviewResult previewUninstall(UninstallPreviewRequest request);

  /**
   * Previews an uninstall with cooperative cancellation support.
   *
   * @param request uninstall preview request
   * @param cancelToken optional cancellation token
   * @return preview result
   */
  PreviewResult previewUninstall(UninstallPreviewRequest request, CancelToken cancelToken);

  /**
   * Previews resources scheduled for deletion by an uninstall without guardrails or state mutation.
   *
   * @param release target release reference
   * @return preview result
   */
  default PreviewResult previewUninstall(ReleaseRef release) {
    return previewUninstall(UninstallPreviewRequest.of(release));
  }

  /**
   * Executes a Kubernetes Server-Side Apply admission dry-run ({@code ?dryRun=All}) and returns a
   * generation-pinned {@code planSha256}.
   *
   * @param request SSA preview request
   * @return admission dry-run preview with {@code planSha256}
   */
  PreviewResult previewServerSideUpgrade(ServerSideUpgradePreviewRequest request);

  /**
   * Executes a Server-Side Apply admission dry-run with cooperative cancellation support.
   *
   * @param request SSA preview request
   * @param cancelToken optional cancellation token
   * @return admission dry-run preview with {@code planSha256}
   */
  PreviewResult previewServerSideUpgrade(
      ServerSideUpgradePreviewRequest request, CancelToken cancelToken);

  /**
   * Executes a Server-Side Apply upgrade after re-verifying the approved generation-pinned {@code
   * expectedPlanSha256}.
   *
   * @param request SSA upgrade request
   * @return SSA upgrade receipt
   */
  ServerSideUpgradeResult upgradeServerSide(ServerSideUpgradeRequest request);

  /**
   * Executes a plan-pinned Server-Side Apply upgrade with cooperative cancellation support.
   *
   * @param request SSA upgrade request
   * @param cancelToken optional cancellation token
   * @return SSA upgrade receipt
   */
  ServerSideUpgradeResult upgradeServerSide(
      ServerSideUpgradeRequest request, CancelToken cancelToken);

  /**
   * Executes a Server-Side Apply upgrade with default execution options after re-verifying the
   * approved generation-pinned {@code expectedPlanSha256}.
   *
   * @param preview identical SSA preview specification
   * @param expectedPlanSha256 approved {@code planSha256} from {@link PreviewResult#planSha256()}
   * @return SSA upgrade receipt
   */
  default ServerSideUpgradeResult upgradeServerSide(
      ServerSideUpgradePreviewRequest preview, String expectedPlanSha256) {
    return upgradeServerSide(ServerSideUpgradeRequest.builder(preview, expectedPlanSha256).build());
  }

  /**
   * Executes a Server-Side Apply upgrade with execution options configured via a lambda builder
   * operator after re-verifying the approved generation-pinned {@code expectedPlanSha256}.
   *
   * @param preview identical SSA preview specification
   * @param expectedPlanSha256 approved {@code planSha256} from {@link PreviewResult#planSha256()}
   * @param configurer SSA upgrade builder operator that must return the supplied builder instance
   * @return SSA upgrade receipt
   */
  default ServerSideUpgradeResult upgradeServerSide(
      ServerSideUpgradePreviewRequest preview,
      String expectedPlanSha256,
      UnaryOperator<ServerSideUpgradeRequest.Builder> configurer) {
    Objects.requireNonNull(configurer, "configurer");
    ServerSideUpgradeRequest.Builder builder =
        ServerSideUpgradeRequest.builder(preview, expectedPlanSha256);
    ServerSideUpgradeRequest.Builder updated =
        Objects.requireNonNull(configurer.apply(builder), "configurer returned null builder");
    if (updated != builder) {
      throw new IllegalArgumentException("configurer must return the supplied builder instance");
    }
    return upgradeServerSide(updated.build());
  }
}
