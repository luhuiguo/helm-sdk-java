# Maven Central 发布手册

`com.luhuiguo.helm:helm-sdk-java` 与 `com.luhuiguo.helm:helm-sdk-java-all` 的 `0.1.0` 和 `0.1.1` 版本均已在 Maven Central 正式发布。其中 `0.1.1`（tag `v0.1.1`，commit `ec95a0d867935c0b23c8d97235f788819c6a29b4`）已完成六平台全绿 CI（[Run 52723671171](https://github.com/luhuiguo/helm-sdk-java/actions/runs/52723671171)），主 JAR 与全部 6 个 native classifier（[Run 52762630893](https://github.com/luhuiguo/helm-sdk-java/actions/runs/52762630893)）及聚合 POM `helm-sdk-java-all:0.1.1`（[Run 52775348297](https://github.com/luhuiguo/helm-sdk-java/actions/runs/52775348297)）均已发布并确认在 `repo1.maven.org` 可正常拉取。每个正式版本发布前均须核实真实提交、版本标签、Apache-2.0 许可、开发者信息及六平台原生验收结果。Java 主 JAR（内置纯 Java 零依赖 RFC 8259 JSON 编解码器，无任何第三方传递依赖与 Shade 重定位开销）加六个 `native-<os>-<arch>` classifier 一次发布，确认均可从 Central 下载后，再单独发布 `all/pom.xml` 聚合 POM（不重复打包二进制）。

## 账户与命名空间准备

1. 打开 [Central Portal](https://central.sonatype.com/)，使用账户登录并查看 `View Namespaces`，确认拥有 `com.luhuiguo` 命名空间发布权限；如需验证或找回旧 OSSRH 命名空间，请参照 [注册命名空间官方说明](https://central.sonatype.org/register/namespace/) 与 [OSSRH 迁移公告](https://central.sonatype.org/pages/ossrh-eol/)。
2. 在 Portal 生成独立的 User Token（不可直接沿用网站登录密码或旧 OSSRH token），切勿将任何 token、密码或 GPG 私钥提交到 Git。

## 本地 Maven 配置（示意，不包含真实凭据）

在本地 Maven `settings.xml` 中配置服务器 ID `central`，通过环境变量或受保护 CI Secret 注入 Portal Token：

```xml
<settings>
  <servers>
    <server>
      <id>central</id>
      <username>${env.CENTRAL_TOKEN_USERNAME}</username>
      <password>${env.CENTRAL_TOKEN_PASSWORD}</password>
    </server>
  </servers>
</settings>
```

发布前需准备合规的 GPG 签名密钥，并按 [Central GPG 要求](https://central.sonatype.org/publish/requirements/gpg/) 将公钥发布至公开密钥服务器；在完成六平台验收与签名核验前不执行发布命令。

## 正式发布（仅在验收与本人授权后执行）

- 确认六个目标平台均已完成原生构建、C ABI 检查、Java FFM 测试以及实际打包 JAR 的 classpath 与 JPMS `--module-path` 冒烟验证。
- 同步更新 `pom.xml` 与 `all/pom.xml` 的正式版本号、`<scm><tag>`（`v<version>`）以及 `<project.build.outputTimestamp>`，并运行 `python scripts/prepare-native-artifacts.py --release` 严格校验单平台独立第三方声明与工具链元数据。
- 本地验收通过后，执行 `mvn -Pcentral-release -Dhelm.sdk.release.ready=true deploy`，生成带源码、Javadoc 和 GPG 签名的发布包上传至 Central Portal 校验队列；默认 `autoPublish=false`，在 Portal 人工复核无误后手动发布。
- 确认主 JAR 与六个 classifier 均可在 Central 正常拉取后，再单独发布 `all/pom.xml`。正式版本不可覆盖。

插件配置参考 [Central Publishing Maven Plugin](https://central.sonatype.org/publish/publish-portal-maven/)。

## GitHub Actions 受控发布流程

在 GitHub Settings → Environments 中创建受保护的 `central` 环境（配置审批人与仅限正式 tag 规则），添加 Environment Secrets：`CENTRAL_TOKEN_USERNAME`、`CENTRAL_TOKEN_PASSWORD`、`GPG_PRIVATE_KEY`（ASCII armor 私钥）和 `GPG_PASSPHRASE`。常规六平台 CI 不接触任何发布凭据。本地生成专用签名密钥（如 `gpg --full-generate-key`，建议 RSA 4096）并妥善备份私钥与吊销证书后，仅通过本地安全流程导入 Secrets。正式 tag 对应的六平台 CI 全绿后，手动触发 `.github/workflows/release.yml`，工作流会校验 tag、`pom.xml`/`all/pom.xml` 的 `<scm><tag>`、六平台产物哈希与独立声明，并在人工确认后上传至 Central Portal 等待最终手动发布；待主包与六个 classifier 在 Maven Central 正式可拉取后，再手动触发 `.github/workflows/release-all.yml`（会先在线校验 7 个制品均已发布并在隔离缓存中验证解析），经审批后签名上传 `helm-sdk-java-all` 聚合 POM 等待人工发布。
