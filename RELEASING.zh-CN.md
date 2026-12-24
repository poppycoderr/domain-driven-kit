# 发布 DDK

[English](./RELEASING.md)

同一个 tag 发布到两个地方：**GitHub Release** 由 CI 构建，附带构建来源证明；**Maven 中央仓库**以 `com.domaindrivenkit` 发布，由维护者构建并签名。构建是可复现的：两边构建出的文件逐字节相同，发布后有一项检查来证明这一点。什么时候发布由维护者决定，本页只写流程。私钥、口令和 token 永远不进本仓库、提交历史、CI 日志或证据文件。

## 一、准备

1. `main` 的 CI 是绿的，并且已经包含这次发布的全部内容。
2. 用一个 PR 把 `CHANGELOG.md` 的 `[Unreleased]` 改成 `[X.Y.Z] - YYYY-MM-DD`，补上概述段落和对比链接。发布说明就取自这一节。
3. 文档站的升级指南有这个版本的一节，并且在用上一个版本生成的项目上演练过。
4. 确认中央仓库这个月还能接受一次发布：

   ```bash
   python3 scripts/check-central-quota.py
   ```

   中央仓库[限制](https://central.sonatype.org/publish/maven-central-publishing-limits/)每个组织每个自然月发布的文件数和版本数，签名和校验和也计入。超过上限时会拒绝发布，而那时 tag 和 GitHub Release 已经公开。脚本把下一次发布加到本月已发布的数量上。默认上限取官方公布的第 90 百分位；请与 [Usage Center](https://central.sonatype.com/publishing/usage) 核对，不一致时用 `--file-limit` 或 `--release-limit` 指定。检查失败就不要打 tag：与下一次发布合并，等到下个月，或者在紧急修复时先向 central-support@sonatype.com 申请提高上限。

## 二、打 tag：GitHub Release

```bash
git switch main && git pull --ff-only
git tag vX.Y.Z
git push origin vX.Y.Z
```

`.github/workflows/release.yml` 用 `scripts/set-release-version.sh` 按 tag 设置版本号，执行 `mvn -B -ntp install -Parchetype-it,release`，为每个文件生成构建来源证明，再以 CHANGELOG 的那一节为说明创建 GitHub Release。只有版本号最高的发布会成为 Latest：旧版本线上的补丁（例如 1.0.1 之后的 0.12.2）以 `--latest=false` 创建。确认流程运行和 Release 都正常后再继续。

## 三、Maven 中央仓库

### 一次性准备

下面这些都在仓库之外。

- **命名空间。** `com.domaindrivenkit` 已经在 [Central Publisher Portal](https://central.sonatype.com/publishing) 上通过 `domaindrivenkit.com` 的 DNS TXT 记录验证。
- **签名密钥。** ASCII 格式的私钥和它的口令放在只有自己能读的文件里（目录 `0700`，文件 `0600`）。用过的密钥：

  | 指纹 | 创建 | 到期 | 签名的版本 |
  |---|---|---|---|
  | `02F5D443996C2388C8039D6CAE07FF4C884256F0`（RSA 4096，[公钥](https://keyserver.ubuntu.com/pks/lookup?op=get&search=0x02F5D443996C2388C8039D6CAE07FF4C884256F0)） | 2026-10-22 | 2028-10-21 | 0.10.0 及以后 |

  这把密钥只有主密钥，没有子密钥。到期前二选一：给它延期，或者换一把新密钥。密钥有效期内做出的签名，过期后仍然有效。

  *延长当前密钥的有效期。* 指纹不变，使用者那边什么都不用改：

  ```bash
  gpg --import <private-key.asc>
  gpg --quick-set-expire <指纹> 2y
  gpg --armor --export-secret-keys <指纹> > <private-key.asc>
  gpg --keyserver hkps://keyserver.ubuntu.com --send-keys <指纹>
  ```

  从 keyserver 取回公钥，确认显示的是新的到期日，再更新上表里的到期日。

  *换成新密钥。* 使用者需要信任一个新指纹：

  ```bash
  gpg --quick-generate-key "Domain Driven Kit Release Signing" rsa4096 sign 2y
  gpg --armor --export-secret-keys <新指纹> > <private-key.asc>
  gpg --keyserver hkps://keyserver.ubuntu.com --send-keys <新指纹>
  ```

  钥匙环里已经有同名的密钥时，`gpg` 会先要求确认；带 `--batch` 时只提示 `already exists`，不加 `--yes` 就什么也不生成，所以要确认确实出现了新指纹。取回新公钥并核对完整指纹，替换仓库之外的签名材料；在上表加一行，并写明旧密钥签到哪个版本为止；更新两份 README 和文档站快速开始里的指纹。旧公钥留在 keyserver 上，它仍然用来验证它签过的版本。
- **Central token。** 在 <https://central.sonatype.com/usertoken> 生成用户 token（[Sonatype 的说明](https://central.sonatype.org/publish/generate-portal-token/)）。token 只显示一次，到期日由生成时指定；当前的 token 有效期到 2027-10-22。每次发布前都要确认它还有效。把它写进 `~/.m2/settings.xml`（权限 `0600`），server id 与 `central` profile 使用的一致：

  ```xml
  <settings>
    <servers>
      <server>
        <id>central</id>
        <username><!-- token 用户名 --></username>
        <password><!-- token 口令 --></password>
      </server>
    </servers>
  </settings>
  ```

### 构建、签名、上传

在这个 tag 的全新克隆里操作，不用自己的工作副本：

```bash
git clone --depth 1 --branch vX.Y.Z https://github.com/poppycoderr/domain-driven-kit.git ddk-release
cd ddk-release
scripts/set-release-version.sh X.Y.Z
python3 scripts/check-bom.py
mvn -B -ntp install -Parchetype-it,release
```

`set-release-version.sh` 和发布流程用的是同一个脚本。除了版本号，它还把 `project.build.outputTimestamp` 设成这个 tag 所在提交的时间，jar 里每个条目都用这个时间，所以这次构建和 GitHub Release 背后的那次构建产出相同的文件。用 JDK 21.0.9 构建，也就是 `release.yml` 固定的补丁版本，`java -version` 要显示这个版本。class jar 和 sources jar 在任何厂商、任何补丁版本的 JDK 21 上都相同；javadoc jar 里带着 JDK 自带的 jQuery UI，它随补丁版本变化（21.0.8 带 1.13.2，21.0.9 带 1.14.1），补丁版本不同，发布后的校验会在每个 javadoc jar 上失败。要换到更新的补丁版本时，这里和 `release.yml` 一起改。CI 对每次改动都会重新构建一遍并比对文件，某个插件不再可复现时会先在那里失败。

然后签名并上传。`central` profile 用 BouncyCastle 签名，不需要安装 `gpg`；开启了 `bestPractices`，私钥和口令只从下面两个环境变量读取：

```bash
MAVEN_GPG_KEY="$(cat <private-key.asc>)" \
MAVEN_GPG_PASSPHRASE="$(cat <口令文件>)" \
mvn -B -ntp -Prelease,central deploy
```

构建会给每个文件签名，排除 `ddk-examples`、`ddk-example-user`、`ddk-example-inventory`、`ddk-mall`，把整个 reactor 打成 `ddk-dependencies/target/central-publishing/central-bundle.zip`，以部署名称 `com.domaindrivenkit:X.Y.Z` 上传（由 profile 里的 `deploymentName` 设定；插件自己的默认名称是 `Deployment`）。因为 `autoPublish=false`、`waitUntil=validated`，Maven 在 Portal 校验完部署后返回，此时还没有任何东西公开。

### 检查，再发布

打开 [Deployments](https://central.sonatype.com/publishing/deployments)，部署 `com.domaindrivenkit:X.Y.Z` 应该是 `VALIDATED`，没有错误。发布前确认：

- 组件正好是预期的 21 个：父 pom `domain-driven-kit`、`ddk-starters`、`ddk-archetypes`、`ddk-dependencies`、`ddk-core`、`ddk-test`、`ddk-mybatis`、12 个 starter 和两个 archetype，没有示例模块；
- 所有坐标都是 `com.domaindrivenkit`，版本都是 `X.Y.Z`；
- 抽查几个文件，例如 BOM 的 POM 及其 `.asc` 和校验和，与本地的部署包一致。

然后点 **Publish**。发布后不能删除或修改。等文件出现在 [repo.maven.apache.org](https://repo.maven.apache.org/maven2/com/domaindrivenkit/) 上，像使用者一样验证一个：

```bash
curl -fsSO https://repo.maven.apache.org/maven2/com/domaindrivenkit/ddk-core/X.Y.Z/ddk-core-X.Y.Z.jar
curl -fsSO https://repo.maven.apache.org/maven2/com/domaindrivenkit/ddk-core/X.Y.Z/ddk-core-X.Y.Z.jar.asc
gpg --verify ddk-core-X.Y.Z.jar.asc ddk-core-X.Y.Z.jar
```

再把 GitHub Release 里的每个文件和中央仓库上的同名文件逐一比对：

```bash
python3 scripts/check-release-checksums.py X.Y.Z
```

脚本下载两边的文件并比较 SHA-256，每一行都应该是 `ok`，最后一行给出一致的文件数。有文件不一致，说明两次构建的源码或设置不同：先查清原因，再对外宣布这次发布。1.1.0 之前的版本不是可复现构建，大部分文件都会不一致。

### 上传失败时

部署包已经生成、上传却失败（例如 `central.sonatype.com:443 failed to respond`）时，Maven 会以错误退出。不要马上重跑 `deploy`：

1. 先看 [Deployments](https://central.sonatype.com/publishing/deployments)。如果失败的那次已经建出了部署，就接着用它（检查，再发布），或者把它丢弃；同一个版本不要留下两个部署。
2. 如果没有，就上传 Maven 已经生成并签好名的部署包，不要重新构建：先记下 `shasum -a 256 ddk-dependencies/target/central-publishing/central-bundle.zip`，然后在 Portal 上点 **Publish Component**，部署名称填 `com.domaindrivenkit:X.Y.Z`，上传这个文件并确认（[Sonatype 的说明](https://central.sonatype.org/publish/publish-portal-upload/)）。
3. 等到 `VALIDATED`，再按上一节检查并发布。

0.10.0 就是这样发布的；它的部署名称是在 Portal 上手动填写的，当时 profile 还没有设定 `deploymentName`。

### Publish 被拒绝时

达到每月上限时，保留已校验的部署，等每月 1 日重置或 Sonatype 提高上限后再按 **Publish**。在那之前，`scripts/ddk.sh` 会安装它的上一个版本，README 和文档站也仍指向上一个版本。

## 四、发布之后

1. **下一个快照。** 用一个 PR 把所有模块、BOM 的 `ddk.version`、两份 archetype README 里的快照示例改成下一个 `-SNAPSHOT`，把根 pom 的 `api.baseline.version` 改成刚发布的版本，并清空 `api-check` 的放行列表。
2. **兼容性 fixture。** 和下一个快照放在同一个 PR 里：用 `-Dddk.version=X.Y.Z` 对已发布的构件运行 `compat/generator`，再用 `compat/install-fixtures.sh X.Y.Z` 把每个文件放到各模块的 `src/test/resources/compat/X.Y.Z/`，与之前版本的放在一起。兼容性测试对每个版本目录各跑一遍；`api.baseline.version` 指向的版本没有 fixture 时测试失败（见 `compat/README.md`）。
3. **文档。** 放在同一个 PR 里：`scripts/docs-version.py X.Y.Z --site <codesphere 目录>` 更新命令和代码片段里的版本号，包括本仓库和文档站；README 里的版本与 `api.baseline.version` 不一致时 CI 会失败。脚本写不了的手工改：两份 README 里介绍这个版本的那句话、两份路线图、路线图配图，以及文档站的首页和升级指南。

## 五、候选版

候选版（例如 `1.0.0-RC1`）用自己的版本号走同样的步骤，不同之处是：

- CHANGELOG 的一节是 `[1.0.0-RC1]`；下一个候选版或正式版各有自己的一节，只列此后的变化。
- 版本号带连字符，所以 GitHub Release 是 pre-release，不会成为 Latest。Maven 把 `1.0.0-RC1` 排在 `1.0.0` 之前，版本范围或「取最新版本」都不会选中它而放过正式版。
- 发布之后：`main` 保持同一个 `-SNAPSHOT`；`api.baseline.version` 改成这个候选版，清空 `api-check` 的放行列表，并加上它的兼容性 fixture。这样候选版之后的任何改动，都会作为相对它的破坏性变化暴露出来。
- 文档：两份 README 和文档站写明候选版以及怎么试用，快速开始仍指向上一个正式版；升级指南里这个版本的一节注明它是候选版。
