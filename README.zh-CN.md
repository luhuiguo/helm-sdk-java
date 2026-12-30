# Helm SDK Java

[![CI](https://github.com/luhuiguo/helm-sdk-java/actions/workflows/ci.yml/badge.svg)](https://github.com/luhuiguo/helm-sdk-java/actions/workflows/ci.yml)
[![Maven Central](https://img.shields.io/maven-central/v/com.luhuiguo.helm/helm-sdk-java)](https://central.sonatype.com/artifact/com.luhuiguo.helm/helm-sdk-java)
[![License](https://img.shields.io/badge/License-Apache--2.0-blue.svg)](LICENSE)
[![Java](https://img.shields.io/badge/Java-22%2B-orange.svg)](https://openjdk.org/projects/jdk/22/)
[![Helm Go SDK](https://img.shields.io/badge/Helm%20SDK-v4.3.3-0f1689.svg)](https://helm.sh/docs/sdk/gosdk/)

基于官方 [Helm Go SDK](https://helm.sh/docs/sdk/gosdk/) **v4.3.3** 与 Java 22+ 稳定 FFM API 的通用 Java SDK。对外**零运行时传递依赖**（内置纯 Java 零依赖 RFC 8259 JSON 编解码器，核心 JAR 仅约 415 KB），不调用 Helm CLI 子进程、不依赖 JNA、不在运行时下载原生库。

[English README](README.md) · [中文使用指南](docs/usage.zh-CN.md) · [Usage Guide](docs/usage.md) · [API 参考](docs/api-reference.md) · [架构](docs/architecture.md) · [能力覆盖](docs/helm-go-sdk-coverage.md) · [验收记录](docs/acceptance.md) · [中文发布手册](docs/publishing.zh-CN.md)

**版本状态：** `0.1.1`（主包、全部 6 个平台 native classifier 及聚合 POM `helm-sdk-java-all`）已在 Maven Central 正式发布（[CI Run 52723671171](https://github.com/luhuiguo/helm-sdk-java/actions/runs/52723671171)、[Release Run 52762630893](https://github.com/luhuiguo/helm-sdk-java/actions/runs/52762630893)、[聚合 POM Run 52775348297](https://github.com/luhuiguo/helm-sdk-java/actions/runs/52775348297)）。基于 C ABI v1（`helm_sdk_abi_version() == 1`）提供 **46 项命名协议操作**，采用**“通用 Helm SDK 核心 + 可选组合式合规护栏（`GuardrailPolicy`）”**分层设计与清晰的领域子包。

## 核心能力

| 领域客户端 | 主要能力 |
| --- | --- |
| `helm.charts()` | `show`（含结构化 `ChartMetadata`）、`template`（含 `skipTests` 与 glob `showOnly`）、`packageChart`、`lint`、`coalesceValues`、`validateValues`、`createChart`（`helm create` / `--starter`）；支持本地目录、`.tgz` 路径及**内存 `.tgz` 字节数组**；支持多层 `ValuesInput`（YAML、`addYamlFile`、`Map`、类型化 `set`/`setString`/`setLiteral`/`setFile` 与根对象 `--set-json`）；内置声明式进程内 `PostRenderer`（标签/注解注入、镜像前缀重写、Merge/JSON Patch 及 `COMBINED`/`SEPARATE`/`NO_HOOKS`）；支持 `strict`、`enableDns`、`subNotes` 与集群感知只读 `lookup` 渲染；`lint` 支持 `withSubcharts` 与 `skipSchemaValidation`。 |
| `helm.clusterCapabilities(...)` 与 `helm.releases(conn)` | 显式 `ClusterConnection`（Bearer/mTLS/Basic/显式 kubeconfig、`ClusterImpersonation` 用户模拟、`SECRET`/`CONFIGMAP`/`SQL` 存储驱动）；`list`（精确 `PENDING_INSTALL`/`PENDING_UPGRADE`/`PENDING_ROLLBACK` 位掩码）、`history`、`get`、`getMetadata`、`getValues`、`getContent`、`status`、基于 `kstatus` 的全工作负载 `readiness`、历史版本结构化 `diffRevisions`；通用 `install`（含 `replace`/`generateName`/`nameTemplate`/`fieldManager`/dry-run `hideSecret`/`notes`/`postRenderer`）、`upgrade`（含 `installIfMissing` 重装 `keepHistory` 已卸载 Release/`fieldManager`/dry-run `hideSecret`/`notes`/`postRenderer`）、`rollback`（含 `fieldManager`）、`uninstall`、`test`；三类只读预览与 generation 锚定 SSA（完整透传 `disableHooks`/`skipCrds`/`rollbackOnFailure`/`cleanupOnFail`/`notes`）；可选 `GuardrailPolicy`（含渲染及集群现有对象 `forbiddenAnnotationKeys`/`forbiddenLabelKeys` 禁用元数据键拦截）。 |
| `helm.repositories(conn)` 与 `helm.generateRepositoryIndex(...)` | 经典 HTTP(S) 仓库 `search`、`resolve`、`pull`（支持同步拉取 `.prov`）、一步式 `pullAndVerify`（均支持 `CancelToken`），以及纯离线 `generateRepositoryIndex`（`helm repo index` 生成与增量 `--merge`）；支持 gzip `index.yaml`（16 MiB / 10 万版本）、受控 3xx 跨源脱敏重定向、mTLS 客户端证书与显式 `insecureSkipVerify`。 |
| `helm.oci(conn)` | 隔离 ORAS 客户端（不读宿主凭据，全部操作支持 `CancelToken`）；`listTags`、`resolve`（返回 `annotations`）、`pull`（返回 `.prov`）、`push`（遵循官方 `org.opencontainers.image.*` 派生 + `Chart.yaml.annotations` + 自定义 `annotations` + 确定性 `creationTime`，默认禁止覆盖或显式 `allowTagOverwrite`）、一步式 `pullAndVerify`、通用 OCI 1.1 工件 `pullArtifact`/`pushArtifact`（支持 `subjectDigest` 与无 tag Referrer）以及 `listReferrers`（OCI 1.1 Referrers API + 自动 tag-schema 回退）；支持 mTLS、显式 `insecureSkipVerify`、GCR/GAR `/v2/token` 与 3xx Blob 重定向。 |
| `helm.dependencies()` | `list`、`buildLocked`、`update`（均支持 `CancelToken`），支持纯离线组装（经典仓库、`oci://` 及 `file://` 本地子目录依赖）以及基于显式仓库/OCI 连接池的受控在线解析（零宿主全局配置）。 |
| `helm.provenance()` | 显式 OpenPGP `verify`、`sign` 与纯内存一步式 `packageAndSign`，支持主签名密钥、Certify-only 主钥+签名子钥、离线 GNU dummy 主钥、传统二进制密钥环、多块拼接 ASCII-armored 密钥环与 GnuPG 2.1+ `.kbx` keybox、返回 `signerIdentities`、可选 `verificationTime` 与内存私钥清零。 |

全部 6 个 OS/架构平台已在 `v0.1.1` 的 GitHub Actions CI（[Run 52723671171](https://github.com/luhuiguo/helm-sdk-java/actions/runs/52723671171)）中通过原生构建、C ABI 冒烟、真实 Java FFM 测试以及独立 Classpath / JPMS 打包 JAR 验证（含 `linux-amd64` 打包 JAR 在最低版本 **JDK 22** 下的运行时验证）。Linux amd64 打包 JAR 另已通过本地 k3s `v1.37.4+k3s1` 集群的 14 阶段真实 Kubernetes 隔离验收，Windows amd64 打包 JAR 另已通过窗口外 Kubernetes `v1.32.9` 集群的 12 阶段真实验收。真实 PostgreSQL SQL 存储、更新版本窗口外 Kubernetes 集群（`1.38+`）以及真实外部仓库/OCI Registry 均作为独立待验收项记录于 [验收记录](docs/acceptance.md)。

## 快速开始

所有领域客户端均支持**两种 API 调用方式**，可按场景自由选择：

| 调用方式 | 适用场景 | 示例写法 |
| --- | --- | --- |
| **Lambda / 直给 `default` 便捷重载** | 日常快速调用、简洁内联 DSL | `helm.charts().template(chart, "demo", "sandbox", req -> req.strict(true))` |
| **显式不可变 `*Request` Builder** | 请求对象复用、审计留痕、配合 `CancelToken` 取消 | `var req = TemplateRequest.builder(chart, "demo", "sandbox").strict(true).build();` |

两种写法的完整示例见 [中文使用指南](docs/usage.zh-CN.md)（[English](docs/usage.md)）。

```java
var helm = HelmClient.load();
var pkg = helm.charts().packageChart(chartDir, req -> req.sourceDateEpochSeconds(1700000000L));
ChartSource chart = pkg.toChartSource();

var rendered = helm.charts().template(chart, "demo", "sandbox", req -> req
    .configureValues(v -> v.addYaml("replicaCount: 2\n").set("service.port", 8080))
    .kubeVersion("v1.36.0")
    .includeCrds(true));

var releases = helm.releases(ClusterConnection.ofKubeconfig(kubeconfigYaml));
var installed = releases.install(ReleaseRef.of("sandbox", "demo"), chart, req -> req
    .configureValues(v -> v.set("replicaCount", 2))
    .guardrails(GuardrailPolicy.strictApplicationProfile()) // 可选护栏
    .configureGuardrails(g -> g.maxResources(20))); // 在严格护栏基础上增量细化
```

## 依赖与模块支持

Maven 坐标：`com.luhuiguo.helm:helm-sdk-java`（当前版本 `0.1.1`），提供**两种依赖引入方式**：

### 方式一：核心包 + 指定平台 Classifier（推荐生产部署）

体积极小，仅引入目标运行环境所需的原生库：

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

### 方式二：便捷聚合 POM（`helm-sdk-java-all`）

一次自动拉取核心 JAR 及全部 6 个平台的 native companion JAR（无重复原生二进制），适合本地开发或跨平台 CLI/桌面应用：

```xml
<dependency>
  <groupId>com.luhuiguo.helm</groupId>
  <artifactId>helm-sdk-java-all</artifactId>
  <version>0.1.1</version>
  <type>pom</type>
</dependency>
```

| 运行平台 | Classifier | JPMS 模块名 | 验收状态（`v0.1.1`） |
| --- | --- | --- | --- |
| Linux x86-64 | `native-linux-amd64` | `com.luhuiguo.helm.runtime.linux.amd64` | CI 原生、FFM、Classpath/JPMS、JDK 22 验证 + 本地 k3s `v1.37.4` |
| Linux ARM64 | `native-linux-arm64` | `com.luhuiguo.helm.runtime.linux.arm64` | CI 原生、FFM、Classpath 与 JPMS JAR 冒烟已通过 |
| Windows x86-64 | `native-windows-amd64` | `com.luhuiguo.helm.runtime.windows.amd64` | CI 原生、FFM、Classpath/JPMS 验证 + K8s `v1.32.9` |
| Windows ARM64 | `native-windows-arm64` | `com.luhuiguo.helm.runtime.windows.arm64` | CI 原生、FFM、Classpath 与 JPMS JAR 冒烟已通过 |
| macOS Intel | `native-darwin-amd64` | `com.luhuiguo.helm.runtime.darwin.amd64` | CI 原生、FFM、Classpath 与 JPMS JAR 冒烟已通过 |
| macOS Apple Silicon | `native-darwin-arm64` | `com.luhuiguo.helm.runtime.darwin.arm64` | CI 原生、FFM、Classpath 与 JPMS JAR 冒烟已通过 |

- 核心 JAR 零运行时传递依赖，声明 `Automatic-Module-Name: com.luhuiguo.helm`；各平台 native classifier JAR 声明独立的 `Automatic-Module-Name: com.luhuiguo.helm.runtime.<os>.<arch>`，完整兼容 classpath 与 JPMS `--module-path`。
- `HelmClient.load()` 支持普通 companion JAR、Spring Boot 嵌套 JAR（`jar:nested:` 与 `BOOT-INF/lib/`）以及经 SHA-256 校验的 shaded/uber JAR；Windows 下按 SHA-256 内容寻址缓存于 `%LOCALAPPDATA%\helm-sdk-java\cache\`（使用 NTFS 精确所有者 SID ACL，彻底避免临时 DLL 泄漏）；Linux `noexec` `/tmp` 环境可通过 `HelmLoadOptions.builder().extractDirectory(...)` 或 `-Dhelm.sdk.native.extractDir=...` 指定解压目录。
- 虚拟线程场景可通过 `HelmLoadOptions.builder().nativeCallExecutor(platformExecutor)` 避免 FFM 阻塞固定载体线程；支持 `CancelToken` 协作取消（`helm_sdk_cancel`）。
- **Kubernetes 版本兼容策略（默认仅警告，不强制拦截）：** Helm v4.3.3 的上游官方测试支持窗口为 Kubernetes **1.34–1.37**，本库将其作为诊断告警参考而非硬性连接门槛。连接旧版（如 1.24–1.33）或更新（1.38+）集群默认正常执行，并通过 `ClusterVersionInfo` 返回非阻断告警（`compatibilityWarning()`、捕获自 Kubernetes API 响应头的 `serverWarnings()` 以及汇总 `allWarnings()`）；旧集群可按需开启 `disableOpenApiValidation(true)`（< 1.27）或 `serverSideApply(false)`/`ServerSideApplyMode.FALSE`（< 1.22）。仅当调用方显式启用 `GuardrailPolicy.builder().requireSupportedKubeVersion(true)`（包括 `strictApplicationProfile()` 在内均默认不启用），或 Chart 自身 `Chart.yaml` 声明了不兼容的 `kubeVersion` 约束时才强制拦截。
- 运行时需添加 `--enable-native-access=ALL-UNNAMED`（classpath）或 `--enable-native-access=com.luhuiguo.helm`（JPMS `--module-path`）。

## 开发与质量门禁

- `mise run quality` 执行完整质量检查（Python 工具测试、SPDX 头、Go 格式/依赖校验/测试/vet、Java 测试、打包、Spotless、Checkstyle、SpotBugs）。
- 原生构建：`sh scripts/build-native.sh` 或 `scripts/build-native.ps1 -CompilerPath <gcc.exe>`（启用 `-ldflags="-s -w"`，Linux 同步应用 `native/helm_sdk.version` 符号隐藏脚本）；使用 `scripts/prepare-native-artifacts.py` 暂存并校验精确制品。
- 许可证：Apache-2.0。
