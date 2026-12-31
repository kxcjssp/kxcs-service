# KXC's service

Minecraft 服务端玩家延迟控制模组，支持 **Fabric / Forge / NeoForge**，覆盖 **1.20.x / 1.21.x / 26.x** 三条版本线。逻辑全部运行在服务端（包括单机内置服务端），被设置的玩家无需安装模组。

## 功能

- **真实延迟**：对指定玩家的网络数据包注入延迟和随机抖动，往返耗时约增加 `延迟(ms)`。
- **显示 ping 覆盖**：修改服务端上报给客户端的延迟值，只改变 Tab 列表等位置显示的 ping，不增加真实延迟。
- **按玩家独立配置**：可为不同玩家设置不同延迟、抖动、显示 ping 和生效模式，支持断线重连与重启后保留。
- **Web 控制台**：
  - 专用服 / 已开 LAN：复用游戏端口，访问 `http://<服务器地址>:<游戏端口>/`。
  - 单人游戏（未开局域网）：自动在 `127.0.0.1:8082` 提供本地控制台，访问 `http://127.0.0.1:8082/`。
  - 访问令牌保存在 `config/player-latency.json` 的 `webToken`，也可在启动日志或 `/plag web` 中查看。
- **游戏配置（热生效）**：Web 页面以分组开关形式列出当前世界的布尔型游戏规则（Gamerule），切换后立即通过原版命令生效并写入存档，无需重启；兼容 1.20.x 旧规则名与 26.x 新规则名。
- **多页面 Web 控制台**：主页面 `/` 为服务器状态总览（版本、端口、在线玩家、延迟/终端/游戏规则概览），另有 `/latency` 延迟管理、`/players` 玩家操作、`/permissions` 权限管理、`/game` 游戏配置、`/server` 服务器配置、`/console` 服务端终端、`/mods` 模组管理、`/settings` 本模组设置独立页面，顶部导航切换。
- **按命令精确权限管理**：`/permissions` 页面提供权限等级 0~4 五套命令模板，支持逐条命令及子命令（如 `effect.give` / `effect.clear`）设置“允许 / 禁止 / 默认”；等级可选“跟随原版”或“严格白名单”模式，并可为指定玩家设置等级及单独命令覆盖。底层通过包装 Brigadier 命令节点 requirement 同时控制执行与 Tab 补全，权限修改后立即向在线玩家重发命令树；控制台、命令方块与函数执行保持原版不受影响。默认接管开关关闭，可在页面开启。
- **玩家操作页**：下拉选择在线玩家与参数，快捷执行游戏模式、状态效果、传送、经验等级、给予物品、踢出及治疗/喂饱/击杀/清空背包/OP 等操作。给予物品动态读取服务端已注册的全部物品（包含原版与模组物品），支持输入 ID 或中文名筛选并按命名空间分组，数量可手动输入（1~9999），附魔栏位默认 3 条并可点击“添加附魔”手动扩充（最多 10 条，可逐条移除）并选择等级（支持“自定义…”手动输入，附魔等级与状态效果等级上限均为 255；附魔书写入附魔书词条），并自动适配 1.20.1 NBT、1.20.2~1.21.4 组件及 1.21.5+/26.x 组件语法。
- **模组管理（`/mods`）**：列出服务端 `mods/` 与 `mods-disabled/` 下的模组 jar，解析 Fabric / Forge / NeoForge 元数据并显示运行状态，支持搜索、启用/禁用（文件移动）、上传安装 jar（最大 32 MB）与删除。Minecraft 不支持运行时热加载/卸载，所有变更在重启服务端后生效，并禁止禁用/删除 KXC's service 自身。配置编辑为实验性功能：需在「本模组设置」页开启「实验性功能」开关（默认关闭），开启后可浏览并编辑 `config/` 下的模组配置文件（`.json` / `.toml` / `.properties` 等，排除本模组自身配置），保存前自动备份到 `config/.kxcs-backups/`，通常需重启对应模组或服务端生效。
- **本模组设置（`/settings`）**：集中修改 KXC's service 配置（延迟功能开关、默认模式、延迟/抖动/显示 ping 上限、Web 控制台与终端开关、允许远程管理、实验性功能开关），保存后写入 `config/player-latency.json` 并立即重载；令牌字段不在页面展示或修改。
- **服务器配置（`/server`）**：编辑服务端根目录 `server.properties` 中常用默认配置（MOTD、最大玩家数、正版验证、白名单、难度与默认模式、世界名称、视野/模拟距离、端口、资源包等），按类型与范围校验并保留注释及其他配置项，保存前自动备份到 `config/.kxcs-backups/`；写入后需重启服务端生效。默认仅允许本机访问（`consoleAllowRemote=false` 时）。
- **网页服务端终端**：在 Web 页面实时查看服务端日志并执行服务端控制台命令（权限等同服务端控制台）。测试版本默认开启，默认仅允许本机访问；使用页面登录令牌 `webToken` 即可访问。
- **游戏内命令**：`/plag` 系列子命令。
- **纯服务端**：单机/局域网/专用服均可使用，房客和联机玩家无需安装。

## 支持矩阵

| 版本线 | 基准版本 | Fabric | Forge | NeoForge |
| --- | --- | --- | --- | --- |
| 1.20.x | 1.20.1（元数据 `[1.20,1.21)`） | `kxcs-service-fabric-1.20.x-0.3.8.jar` | `kxcs-service-forge-1.20.x-0.3.8.jar` | `kxcs-service-neoforge-1.20.x-0.3.8.jar` |
| 1.21.x | 1.21.1（元数据 `[1.21,1.22)`） | `kxcs-service-fabric-1.21.x-0.3.8.jar` | `kxcs-service-forge-1.21.x-0.3.8.jar` | `kxcs-service-neoforge-1.21.x-0.3.8.jar` |
| 26.x | 26.4.1（元数据 `[26,27)`，已实测 26.1.2） | `kxcs-service-fabric-26.x-0.3.8.jar` | `kxcs-service-forge-26.x-0.3.8.jar` | `kxcs-service-neoforge-26.x-0.3.8.jar` |

发布文件位于 `dist/` 目录，汇总包为 `kxcs-service-0.3.8-all-loaders.zip`；也可从 [GitHub Releases](https://github.com/kxcjssp/kxcs-service/releases) 下载当前或历史版本的 9 个 jar 附件。

## 安装

1. 选择与服务端加载器、游戏版本线对应的 jar（见上表）。
2. 将 jar 放入服务端或单人游戏客户端的 `mods/` 目录：
   - Fabric 需要安装对应版本的 Fabric Loader 与 Fabric API。
   - Forge / NeoForge 需要安装对应版本的加载器。
3. 启动游戏或服务端，日志中出现 `KXC's service 已加载` 即加载成功。

## Web 控制台

- **专用服 / LAN**：与游戏同端口，在浏览器打开 `http://<服务器地址>:<游戏端口>/`（默认 25565）。同一端口会自动识别 HTTP 请求，普通 Minecraft 连接不受影响。
- **单人游戏（未开局域网）**：打开 `http://127.0.0.1:8082/`。该端口仅监听本机回环地址；退出世界/停服时自动关闭。
- **令牌**：首次启动自动生成，位于 `config/player-latency.json` 的 `webToken`，页面首次访问时输入即可。

页面可以查看在线玩家、修改每个玩家的启用状态、模式、延迟、抖动、显示 ping，也支持添加离线玩家配置、重载配置和更换令牌。

### 权限管理

- `/permissions` 页面由顶部“按命令精确权限接管”开关控制是否生效（默认关闭，配置与规则可先编辑保存）。
- **权限等级模板**：默认 5 个等级（0~4 级）。每个等级可选择：
  - **跟随原版**：未单独设置的命令回退原版判定，适合平滑迁移；
  - **严格白名单**：未明确“允许”的命令全部禁止，适合完全自定义每个等级可用命令。
- 页面列出服务端当前注册的全部顶层命令及子命令（包含模组命令），每条命令旁显示中文作用说明，并可在名称后设为“默认 / 允许 / 禁止”，支持搜索与批量设置；例如只允许 `effect give`、禁止 `effect clear`。等级使用中文说明标注（0 级·普通玩家、1 级·基础成员、2 级·游戏管理、3 级·服务器管理、4 级·服主）。
- **玩家权限分配**：为在线或已有记录的玩家选择 0~4 等级，并可配置仅对该玩家生效的单独命令覆盖（优先于等级模板）。
- 权限规则保存在 `config/player-latency-permissions.json`，并在日志中记录审计记录；页面可查看最近 80 条变更记录。
- 通过包装 Brigadier 命令节点 requirement，实现执行拦截与 Tab 补全/命令树同步隐藏；修改后立即向在线玩家重发命令树。控制台、命令方块、函数等非玩家来源保持原版行为；权限服务异常时回退原版判定。
- 权限管理接口复用现有登录令牌，并默认仅允许本机回环访问（与终端一致，远程需开启 `consoleAllowRemote`）。

### 服务端终端

- `/console` 页面的服务端终端面板实时显示服务端日志（约 0.6 秒轮询刷新），输入框可执行全部 Minecraft 服务端命令（如 `say hello`、`list`、`op <玩家>`、`stop`），支持历史命令上下键、清空日志与自动滚动。
- 页面登录与终端共用同一个 `webToken`，启动日志只打印一个访问令牌。
- 默认仅允许本机回环地址访问终端；需要远程管理专用服时，将配置中的 `consoleAllowRemote` 改为 `true`（请务必保管好 `webToken`，终端权限等同于服务端控制台）。

## 命令

命令前缀为 `/plag`，除 `info` 外需要 OP 权限等级 2（单人游戏需要开启作弊/拥有 OP 权限）。

| 命令 | 说明 |
| --- | --- |
| `/plag set <玩家> <延迟ms> [抖动ms]` | 设置真实延迟并默认启用（模式为 both 时同时设置显示 ping） |
| `/plag display <玩家> <ping值\|reset>` | 设置或清除显示 ping（`reset` 表示自动跟随延迟值） |
| `/plag mode <玩家> <real\|display\|both>` | 切换模式：仅真实 / 仅显示 / 真实+显示 |
| `/plag reset <玩家>` | 清除该玩家配置 |
| `/plag list` | 列出全部配置 |
| `/plag info [玩家]` | 查看配置（不填玩家查看自己） |
| `/plag reload` | 重新加载配置文件 |
| `/plag web` | 显示 Web 控制台地址与访问令牌 |

## 延迟模式说明

- `real`（真实延迟）：延迟数据包，游戏操作会真的变慢。
- `display`（仅显示）：只覆盖显示的 ping 数值，游戏不卡。
- `both`（真实 + 显示，默认）：真实延迟生效，同时把显示 ping 覆盖为 `显示 ping`（留空则自动等于延迟值）。
- `显示 ping` 为固定展示值，并非真实网络延迟；需要操作延迟感时请调整 **延迟(ms)** 和 **抖动(ms)**。

## 配置文件

延迟配置路径：`config/player-latency.json`（单机与专用服均在各自游戏目录的 `config/` 下）。

权限管理配置单独保存在 `config/player-latency-permissions.json`，包含接管开关 `enabled`、等级 `levels`（`0`~`4` 对应 `mode` 与 `rules`）以及玩家 `players`（等级与单独命令覆盖）。

主要字段：

| 字段 | 说明 |
| --- | --- |
| `enabled` | 全局开关 |
| `defaultMode` | 新配置默认模式：`REAL` / `DISPLAY` / `BOTH` |
| `maxDelayMs` / `maxJitterMs` | 延迟与抖动上限（默认 5000 / 2000） |
| `maxDisplayPingMs` | 显示 ping 上限（默认 99999） |
| `webEnabled` | 是否启用 Web 控制台 |
| `webToken` | Web 控制台访问令牌 |
| `consoleEnabled` | 是否启用网页服务端终端（默认 `true`） |
| `consoleAllowRemote` | 终端、玩家操作、权限管理、模组管理与设置保存是否允许非本机访问（默认 `false`，仅本机回环） |
| `experimentalFeatures` | 实验性功能开关（默认 `false`）；开启后允许在 `/mods` 页面编辑 `config/` 下模组配置文件 |
| `profiles` | 以玩家 UUID 为键的配置，包含 `enabled`、`mode`、`delayMs`、`jitterMs`、`displayPingMs`、`name` |

修改后可通过 Web 页面“重载配置”或 `/plag reload` 立即生效。

## 构建

构建环境：Gradle 9.9.4；JDK 17（1.20.x）、JDK 21（1.21.x）、JDK 25（26.x）。各加载器目录均为独立 Gradle 工程：

```bash
# Fabric
cd fabric
gradle :v1_20:build :v1_21:build :v26:build

# Forge
cd forge
gradle :v1_20:build :v1_21:build :v26:build

# NeoForge
cd neoforge
gradle :v1_20:build :v1_21:build :v26:build
```

说明：

- Forge 1.20.1 运行时使用 SRG 成员名，构建时通过 renamer 生成重命名后的发布 jar，需要可用的 JDK 8 供 ForgeGradle 处理映射。
- NeoForge 构建需要能够访问 `maven.neoforged.net`（或自行配置镜像仓库）。
- 26.x 起 Minecraft 不再混淆，Fabric 使用新插件 id `net.fabricmc.fabric-loom`，不需要 mappings；Forge/NeoForge 26.x 使用对应新版构建插件与事件总线 API。

## 项目结构

```text
common/    纯 Java 核心：配置、会话管理、命令解析、Netty 延迟注入、HTTP/Web 控制台
fabric/    Fabric 适配（1.20.x / 1.21.x / 26.x + shared 共享源）
forge/     Forge 适配（1.20.x / 1.21.x / 26.x + shared 共享源）
neoforge/  NeoForge 适配（1.20.x / 1.21.x / 26.x + shared 共享源）
dist/      构建好的 0.3.8 发布 jar 与汇总压缩包
```

## 验证情况与注意事项

- 已在 **Fabric 1.20.1** 与 **Fabric 26.1.2** 上完成运行期验证，包括模组加载、玩家加入、真实延迟、配置持久化、同端口 Web UI 与鉴权；在 Fabric 26.1.2 上验证了网页终端日志流、命令执行、令牌鉴权与页面交互；0.2.9 在 Fabric 26.1.2 上验证了扩充后的物品 ID、`give ... [enchantments={...}]` 附魔语法、数量手动输入（1~9999）、附魔栏位动态扩充与自定义附魔/效果等级（1~255）输入。0.3.8 在 Fabric 26.1.2 上验证了命令树扫描（451 条命令/子命令）、权限页面与 API（等级模板、玩家等级与覆盖、审计）、配置持久化，以及命令节点 requirement 包装后 allow/deny/inherit、严格模式、子命令放行与禁止、控制台豁免等核心判定；0.3.8 在 Fabric 26.1.2 上验证了模组管理 API（元数据解析、启停/上传/删除、待重启提示、本模组自身保护）、本模组设置页与实验性功能开关、实验性模组配置编辑与备份；此前 0.3.2 已在此环境验证全物品目录 API（读取服务端全部已注册物品，含模组物品）、物品 ID 校验与完整命名空间 give 命令生成、页面筛选与分组。
- Forge / NeoForge 以及其他版本线已完成构建与产物结构校验，尚未逐一进行完整运行期联调；使用中如遇问题请附带 `logs/latest.log` 反馈。
- 单人游戏未开 LAN 时没有游戏 TCP 端口，Web UI 使用本地 `127.0.0.1:8082`；开启 LAN 后也可继续通过 LAN 端口访问同端口 Web UI。
- 模组管理的启停、上传与删除写入磁盘后需重启服务端生效；Windows 下正在运行的模组 jar 会被 JVM 锁定，在线移动/删除会返回明确的文件占用提示，可停止服务端后手动处理（已禁用或未加载的模组不受影响）。模组配置编辑属于实验性功能，默认关闭，开启后保存前自动备份到 `config/.kxcs-backups/`。
- 内部 mod id 保持为 `playerlatency`，配置文件仍为 `config/player-latency.json`，命令仍为 `/plag`，以便与旧版本配置兼容。
- 兼容性属于尽力适配宽版本范围：若在非基准小版本上遇到类/字段差异导致功能不可用，可按版本线单独构建对应版本。