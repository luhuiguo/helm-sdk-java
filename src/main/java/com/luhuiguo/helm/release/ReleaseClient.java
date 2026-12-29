// SPDX-License-Identifier: Apache-2.0

package com.luhuiguo.helm.release;

import com.luhuiguo.helm.CancelToken;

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
   * Reads live Kubernetes {@code apps/v1} Deployment readiness observations for a release.
   *
   * @param request readiness request
   * @return Deployment readiness assessment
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
}
