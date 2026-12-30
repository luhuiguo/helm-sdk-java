# 使用指南

本文档介绍 **Helm SDK Java (`0.1.1`)** 的完整端到端用法，涵盖本地 Chart 操作、Kubernetes Release 生命周期管理、合规护栏、经典 HTTP(S) 仓库、OCI 1.1 Registry 与 Referrer、依赖管理、OpenPGP 来源签名与校验以及生产运行时配置。

参见：[English Usage Guide](usage.md) · [API 参考](api-reference.md) · [架构说明](architecture.md) · [Helm Go SDK 覆盖对照](helm-go-sdk-coverage.md)

---

## 1. 依赖引入与 JVM 配置

### Maven 坐标（两种依赖方式）

#### 方式一：核心包 + 指定平台 Classifier（推荐生产部署）

仅引入零传递依赖的核心 JAR（约 `415 KB`）以及目标运行环境对应的 native companion classifier，镜像与部署体积极小：

```xml
<dependency>
  <groupId>com.luhuiguo.helm</groupId>
  <artifactId>helm-sdk-java</artifactId>
  <version>0.1.1</version>
</dependency>
<dependency>
  <groupId>com.luhuiguo.helm</groupId>
  <artifactId>helm-sdk-java</artifactId>
  <version>0.1.1</version>
  <classifier>native-linux-amd64</classifier>
</dependency>
```

#### 方式二：便捷聚合 POM（`helm-sdk-java-all`）

一次自动拉取核心 JAR 及全部 6 个平台的 native companion JAR（`linux-amd64`、`linux-arm64`、`windows-amd64`、`windows-arm64`、`darwin-amd64`、`darwin-arm64`），无重复原生二进制，适合本地开发或跨平台 CLI / 桌面工具：

```xml
<dependency>
  <groupId>com.luhuiguo.helm</groupId>
  <artifactId>helm-sdk-java-all</artifactId>
  <version>0.1.1</version>
  <type>pom</type>
</dependency>
```

### 两种 API 调用方式

所有领域客户端（`charts()`、`releases(conn)`、`repositories(conn)`、`oci(conn)`、`dependencies()`、`provenance()`）均同时支持两种风格：

| 调用方式 | 适用场景 | 说明 |
| --- | --- | --- |
| **Lambda / 直给 `default` 便捷重载** | 日常内联调用、代码简洁 | 例如 `releases.install(ref, chart, req -> req.values(values).createNamespace(true))` |
| **显式不可变 `*Request` Builder** | 请求对象复用、审计留痕、配合 `CancelToken` 取消 | 例如 `var req = InstallRequest.builder(ref, chart).values(values).build(); releases.install(req, token);` |

### 必需的 JVM 启动参数（Java 22+）

- **Classpath：** `--enable-native-access=ALL-UNNAMED`
- **JPMS (`--module-path`)：** `--enable-native-access=com.luhuiguo.helm`

### 加载客户端（建议全局复用单一实例）

`HelmClient` 线程安全，底层复用进程级 Go 共享运行时。每个 JVM 建议创建并复用一个实例：

```java
import com.luhuiguo.helm.HelmClient;
import java.nio.file.Path;
import java.util.concurrent.Executors;

// 默认加载（支持普通 companion JAR、Spring Boot 嵌套 JAR 以及经校验的 uber JAR）
HelmClient helm = HelmClient.load();

// 生产环境配置：自定义解压目录（应对 Linux noexec /tmp）+ 平台线程池（避免固定虚拟线程载体线程）
HelmClient configured =
    HelmClient.load(
        opts ->
            opts.extractDirectory(Path.of("/var/lib/myapp/helm-native"))
                .nativeCallExecutor(Executors.newFixedThreadPool(8)));
```

---

## 2. Chart、Values、Post-Rendering 与 Lint

### 统一 `ChartSource`（目录、`.tgz` 文件路径或内存字节数组）

```java
import com.luhuiguo.helm.ChartSource;
import com.luhuiguo.helm.PackageResult;
import com.luhuiguo.helm.chart.ShowSection;
import java.nio.file.Path;

// 使用固定时间戳打包本地 Chart 目录，实现可复现构建
PackageResult pkg =
    helm.charts()
        .packageChart(
            Path.of("/abs/path/to/mychart"), req -> req.sourceDateEpochSeconds(1700000000L));

// 直接在内存中复用并绑定 SHA-256 校验（无需落盘临时文件）
ChartSource chart = pkg.toChartSource(); // 等价于 ChartSource.fromPackage(pkg)

// 查看 Chart.yaml 原文与结构化 ChartMetadata
var show = helm.charts().show(chart, ShowSection.ALL);
show.metadata().ifPresent(meta -> {
  System.out.println(meta.name() + "@" + meta.version());
  System.out.println("Maintainers: " + meta.maintainers());
  System.out.println("Dependencies: " + meta.dependencies());
});
```

### 分层 `ValuesInput`

`ValuesInput` 严格遵循官方 Helm 优先级顺序合并：YAML 文档（从左到右）→ 结构化 `Map<String, Object>` → `--set-json`（支持 `key=jsonValue` 与根 JSON 对象 `{...}`）→ `--set` → `--set-string` → `--set-file` → `--set-literal`。

```java
import com.luhuiguo.helm.ValuesInput;
import java.nio.file.Path;
import java.util.Map;

ValuesInput values =
    ValuesInput.builder()
        .addYaml("replicaCount: 2\n")
        .addYamlFile(Path.of("/abs/path/to/prod-values.yaml"))
        .values(Map.of("image", Map.of("tag", "2.1.0")))
        .setJson("{\"featureFlags\":{\"canary\":true},\"ports\":[80,443]}")
        .set("service.port", 8080)
        .setString("releaseCode", "0042")
        .setFile("tls.caBundle", Path.of("/abs/path/to/ca.crt"))
        .setLiteral("raw.label", "a,b=c")
        .build();
```

### 渲染（`template`）、`skipTests`、glob `showOnly` 与 `PostRenderer`

```java
import com.luhuiguo.helm.chart.ManifestPatchRule;
import com.luhuiguo.helm.chart.ManifestPatchTarget;
import com.luhuiguo.helm.chart.PostRenderStrategy;
import com.luhuiguo.helm.chart.PostRenderer;

PostRenderer postRenderer =
    PostRenderer.builder()
        .strategy(PostRenderStrategy.NO_HOOKS)
        .addLabel("platform.example.com/managed-by", "release-engine")
        .addPodTemplateAnnotation("prometheus.io/scrape", "true")
        .imageRegistryPrefix("registry.internal")
        .addJsonPatch(
            new ManifestPatchRule(
                ManifestPatchTarget.ofKind("Deployment"),
                "[{\"op\":\"add\",\"path\":\"/spec/revisionHistoryLimit\",\"value\":5}]"))
        .build();

var rendered =
    helm.charts()
        .template(
            chart,
            "demo",
            "prod",
            req ->
                req.values(values)
                    .kubeVersion("v1.36.0")
                    .includeCrds(true)
                    .strict(true)
                    .skipTests(true)
                    .addShowOnly("templates/workloads/*.yaml") // 支持精确路径或 glob 模式
                    .postRenderer(postRenderer));

String manifestYaml = rendered.manifest();
String notes = rendered.notes();
```

如需在渲染期间启用只读集群 `{{ lookup ... }}`，请在 `TemplateRequest.Builder` 上传入 `.clusterConnection(conn)`。

### 脚手架创建、值合并、Schema 校验与 Lint

```java
var created = helm.charts().createChart("orders", req -> req.version("0.1.0"));
var coalesced = helm.charts().coalesceValues(chart, values);
var validated = helm.charts().validateValues(chart, values);
var lint =
    helm.charts()
        .lint(chart, "prod", req -> req.values(values).strict(true).withSubcharts(true));
```

---

## 3. 集群连接与 Release 生命周期

### 显式 `ClusterConnection`（不隐式读取宿主 kubeconfig）

SDK 永远不会自动读取 `~/.kube/config` 或环境变量 `KUBECONFIG`，必须显式传入连接信息：

```java
import com.luhuiguo.helm.cluster.ClusterConnection;
import com.luhuiguo.helm.cluster.StorageDriver;
import java.net.URI;
import java.time.Duration;

// 方式 A：显式 API Server + Bearer Token + 自定义 CA + 用户模拟（Impersonation）
ClusterConnection conn =
    ClusterConnection.builder(URI.create("https://k8s.example.com:6443/k8s/clusters/c-prod"))
        .caCertificatePem(caPem)
        .bearerToken(token)
        .storageDriver(StorageDriver.SECRET) // SECRET | CONFIGMAP | SQL（SQL 请使用 .sqlStorage(dsn)）
        .impersonation("deployer@example.com", imp -> imp.addGroup("release-admins"))
        .timeout(Duration.ofSeconds(60))
        .build();

// 方式 B：显式传入 kubeconfig YAML（已禁用 exec / auth-provider 外部插件）
ClusterConnection fromKubeconfig =
    ClusterConnection.fromKubeconfig(kubeconfigYaml).kubeContext("prod").build();
ClusterConnection defaultKubeconfig = ClusterConnection.ofKubeconfig(kubeconfigYaml);
```

### Kubernetes 版本兼容策略（默认仅告警，不强制拦截）

Helm v4.3.3 的上游官方测试支持窗口为 Kubernetes `1.34–1.37`。连接更旧或更新的集群默认仍可正常执行，并通过 `ClusterVersionInfo.compatibilityWarning()`、`serverWarnings()`（来自 Kubernetes API 响应头 `Warning`）与 `allWarnings()` 返回非阻断诊断告警。

```java
var caps = helm.clusterCapabilities(conn);
caps.cluster().allWarnings().forEach(System.err::println);
```

### Install、读取、Readiness、Upgrade、Diff、Rollback、Test 与 Uninstall

```java
import com.luhuiguo.helm.release.*;
import java.util.EnumSet;

ReleaseClient releases = helm.releases(conn);
ReleaseRef ref = ReleaseRef.of("prod", "orders");

// Install：指定自定义 SSA fieldManager 与等待策略（也可使用显式 *Request Builder）
InstallResult installed =
    releases.install(
        ref,
        chart,
        req ->
            req.values(values)
                .createNamespace(true)
                .serverSideApply(true)
                .fieldManager("my-platform")
                .waitStrategy(WaitStrategy.WATCHER));
installed.notes().ifPresent(System.out::println);

// Dry-run 安装并隐藏 Kubernetes Secret 内容
InstallResult dryRun =
    releases.install(
        ref, chart, req -> req.dryRunStrategy(DryRunStrategy.SERVER).hideSecret(true));

// 精确 Pending 状态过滤查询
ReleasePage pendingUpgrades =
    releases.listInNamespace(
        "prod", req -> req.statuses(EnumSet.of(ReleaseStatus.PENDING_UPGRADE)));

// 基于 kstatus 的全工作负载就绪状态与轻量级元数据
ReleaseReadinessResult readiness = releases.readiness(ref);
boolean allReady = readiness.allReady();
ReleaseMetadataInfo meta = releases.getMetadata(ref);

// Upgrade（开启 installIfMissing=true 时，也可安全重装 keepHistory 的 UNINSTALLED Release）
UpgradeResult upgraded =
    releases.upgrade(
        ref,
        chart,
        req ->
            req.values(values)
                .installIfMissing(true)
                .fieldManager("my-platform")
                .rollbackOnFailure(true));

// 结构化历史版本对比
DiffReleaseRevisionsResult diff =
    releases.diffRevisions(new DiffReleaseRevisionsRequest(ref, 1, 2, true));

// 执行已存储的 Helm test hook 并捕获 Pod 日志
ReleaseTestResult testRes = releases.test(ref, req -> req.captureLogs(true));

// 回滚与卸载
releases.rollback(ref, 1, req -> req.fieldManager("my-platform"));
releases.uninstall(ref, req -> req.keepHistory(false));
```

---

## 4. Generation 锚定 Server-Side Apply 与可选 `GuardrailPolicy`

### 两阶段 Generation 锚定 Server-Side Apply

`previewServerSideUpgrade` 会执行 Kubernetes SSA `?dryRun=All`，返回绑定线上资源 UID 与 `metadata.generation`（不受控制器 status/`resourceVersion` 抖动影响）、Chart/Values/Hooks 摘要以及 `fieldManager`、`forceConflicts`、`disableHooks`、`skipCrds` 的 `planSha256`：

```java
ServerSideUpgradePreviewRequest ssaSpec =
    ServerSideUpgradePreviewRequest.builder(ref, chart)
        .values(values)
        .fieldManager("my-platform")
        .disableHooks(false)
        .skipCrds(true)
        .subNotes(true)
        .build();

PreviewResult preview = releases.previewServerSideUpgrade(ssaSpec);
String approvedPlanSha = preview.planSha256().orElseThrow();

// 仅当线上计划与已审批摘要一致时才会真正执行
ServerSideUpgradeResult applied =
    releases.upgradeServerSide(
        ssaSpec,
        approvedPlanSha,
        req ->
            req.rollbackOnFailure(true) // 会自动将 HOOK_ONLY 提升为 WATCHER
                .cleanupOnFail(true));
```

### 可组合的 `GuardrailPolicy`

可按需为任意生命周期或预览操作附加合规护栏，不会限制通用 SDK 调用方。违规会在写入前直接拦截并抛出 `HelmErrorCode.POLICY_VIOLATION` 与 `MutationOutcome.NOT_ATTEMPTED`：

```java
import java.util.List;

GuardrailPolicy policy =
    GuardrailPolicy.builder()
        .allowedKinds(List.of("v1/ConfigMap", "v1/Service", "apps/v1/Deployment"))
        .maxResources(20)
        .disallowExternalServiceExposure(true)
        .disallowCrds(true)
        .requireHelmOwnership(true)
        // 同时拦截渲染清单与集群已有对象上的禁用元数据键
        .addForbiddenAnnotationKey("argocd.argoproj.io/*")
        .addForbiddenLabelKey("fleet.cattle.io/*")
        .expectedLatestRevision(2)
        .build();
```

内置预设：`GuardrailPolicy.namedConfigMapsOnly()` 与 `GuardrailPolicy.strictApplicationProfile()`。可通过 `policy.toBuilder()` 或请求 Builder 上的 `configureGuardrails(g -> g.maxResources(20))` 在预设基础上增量调整；传入 `guardrails(null)` 可清除可选护栏。

---

## 5. 经典 HTTP(S) Chart 仓库

```java
import com.luhuiguo.helm.CancelToken;
import com.luhuiguo.helm.repository.*;
import java.net.URI;

RepositoryConnection repoConn =
    RepositoryConnection.builder(URI.create("https://charts.internal.example.com/repo"))
        .authentication(RepositoryAuthentication.bearer(repoToken))
        .caCertificatePem(caPem)
        .clientCertificate(clientCertPem, clientKeyPem) // 可选 mTLS 客户端证书
        .addAllowedArtifactOrigin(URI.create("https://cdn.internal.example.com"))
        .build();

RepositoryClient repo = helm.repositories(repoConn);
CancelToken cancel = new CancelToken();

var found = repo.search(SearchRepositoryChartsRequest.builder().query("orders").build(), cancel);
var pulled =
    repo.pull(
        PullRepositoryChartRequest.builder("orders")
            .version("^1.0.0")
            .fetchProvenance(true)
            .build(),
        cancel);

// 一步完成拉取与 OpenPGP 验签
var verified =
    repo.pullAndVerify(
        PullAndVerifyRepositoryChartRequest.builder(
                PullRepositoryChartRequest.builder("orders").version("1.2.3").build())
            .publicKeyBytes(publicKeyRingBytes)
            .build(),
        cancel);

// 纯离线生成或增量合并仓库 index.yaml
var index =
    helm.generateRepositoryIndex(
        req ->
            req.addChart(pkg)
                .baseUrl(URI.create("https://charts.internal.example.com/repo")));
```

---

## 6. OCI Registry、Chart 注解与 OCI 1.1 Referrers

### 推送 Chart（自动派生标准 OCI 注解与可复现 `creationTime`）

`push` 会自动派生 Helm 官方 `org.opencontainers.image.*` 注解（`title`、`version`、`description`、`url`、`source`、`authors`、`created`），叠加 `Chart.yaml.annotations` 并合并请求自定义 `annotations`（禁止覆盖不可变的 `title`/`version`）：

```java
import com.luhuiguo.helm.oci.*;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;

OciRegistryConnection ociConn =
    OciRegistryConnection.builder(URI.create("https://registry.internal.example.com"), "org/charts/orders")
        .authentication(RepositoryAuthentication.basic(user, password))
        .caCertificatePem(caPem)
        .clientCertificate(clientCertPem, clientKeyPem) // 可选 mTLS 客户端证书
        .build();

OciClient oci = helm.oci(ociConn);

PushOciChartResult pushed =
    oci.push(
        chart,
        req ->
            req.provenance(provBytes)
                .creationTime(Instant.parse("2026-12-30T00:00:00Z")) // 可复现 manifest 摘要
                .addAnnotation("org.opencontainers.image.revision", "a1b2c3d")
                .allowTagOverwrite(false));

// resolve 会返回合并后的全部 OCI manifest 注解
OciChartDescriptor desc = oci.resolve(OciChartSelector.tag(pushed.tag()));
String gitRev = desc.annotations().get("org.opencontainers.image.revision");
```

### OCI 1.1 Referrers（挂载无 Tag SBOM / Attestation 与列表查询）

```java
// 将无 tag SPDX SBOM 直接挂载到已推送 Chart 的 manifest digest
PushOciArtifactResult sbom =
    oci.pushArtifact(
        PushOciArtifactRequest.builderForSubject(
                pushed.manifestDigest(),
                "application/vnd.spdx+json",
                sbomJson.getBytes(StandardCharsets.UTF_8))
            .addAnnotation("org.example.tool", "syft")
            .build());

// 查询已挂载的 Referrers（优先使用 OCI 1.1 Referrers API，自动回退 tag-schema）
OciReferrerListResult referrers =
    oci.listReferrers(
        pushed.manifestDigest(), req -> req.artifactType("application/vnd.spdx+json"));

// 按 digest 拉取 referrer 工件
PullOciArtifactResult pulledSbom = oci.pullArtifact(referrers.referrers().get(0).digest());
```

---

## 7. Chart 依赖管理（离线与受控在线）

```java
import com.luhuiguo.helm.dependency.*;

// 查看声明的依赖与已 vendored 状态
DependencyListResult list = helm.dependencies().list(chart);

// 更新 Chart.lock，并从本地 file:// 目录及显式远程连接池组装子 Chart
DependencyResult assembled =
    helm.dependencies()
        .update(
            DependencyRequest.builder(ChartSource.directory(umbrellaDir))
                .addArtifact(DependencyArtifact.of(ChartSource.directory(localSubDir), "file://../local-sub"))
                .addRepository(repoConn)
                .addOciRegistry("oci://registry.internal.example.com/org/charts", ociConn)
                .build());

// 可直接将 assembled.toChartSource() 传入 template() / install() / upgrade()
```

---

## 8. OpenPGP 来源签名、多块密钥环与 `.kbx` Keybox

`verify` 支持传统二进制密钥环、多块拼接 ASCII-armored 公钥环与 GnuPG 2.1+ `.kbx` keybox，并返回 `signerIdentities()`。`sign` 与 `packageAndSign` 支持主签名密钥、Certify-only 主钥+签名子钥与离线 GNU dummy 主钥，签名完成后清零私钥内存缓冲。

```java
import com.luhuiguo.helm.chart.PackageRequest;
import com.luhuiguo.helm.provenance.*;

// 在内存中一步完成打包与签名
PackageAndSignResult pkgSigned =
    helm.provenance()
        .packageAndSign(
            PackageAndSignRequest.builder(PackageRequest.of(chartDir))
                .privateKeyPath(Path.of("/secure/signing-key.asc"))
                .passphrase(passphraseChars) // 由调用方或 builder 副本清零
                .build());

// 使用多块 .asc 公钥环或 GnuPG pubring.kbx 验签
VerifyProvenanceResult receipt =
    helm.provenance()
        .verify(
            pkgSigned.archive().toChartSource(),
            pkgSigned.archive().fileName(),
            req ->
                req.provenanceBytes(pkgSigned.signature().provenance())
                    .publicKeyPath(Path.of("/secure/pubring.kbx"))
                    .expectedSignerFingerprint(expectedFingerprint));
System.out.println("Verified signer identities: " + receipt.signerIdentities());
```

---

## 9. 协作取消、虚拟线程与错误处理

### 协作式取消（`CancelToken`）

所有集群、仓库、OCI、依赖、`template` 及来源验签/签名方法均提供 `CancelToken` 重载，通过 `helm_sdk_cancel` 将取消信号传递到执行中的 Go `context.Context`：

```java
CancelToken token = new CancelToken();
// 在另一线程或定时器中触发取消：
token.cancel();

var page = releases.list(ListReleasesRequest.inNamespace("prod").build(), token);
```

### 结构化 `HelmException`

```java
import com.luhuiguo.helm.HelmErrorCode;
import com.luhuiguo.helm.HelmException;
import com.luhuiguo.helm.MutationOutcome;

try {
  releases.upgrade(upgradeReq);
} catch (HelmException ex) {
  HelmErrorCode code = ex.errorCode();
  MutationOutcome outcome = ex.mutationOutcome().orElse(null); // NOT_ATTEMPTED 或 INDETERMINATE
  ex.httpStatus().ifPresent(status -> System.err.println("HTTP " + status));
  ex.k8sReason().ifPresent(reason -> System.err.println("K8s Reason: " + reason));
  System.err.println("Safe details: " + ex.details());
}
```
