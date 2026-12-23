# Period Widget · 经期助手

安卓桌面小组件：记录经期，预测下次经期、排卵日与易孕期。数据只存在本机。

> 版本更新内容见 [CHANGELOG.md](CHANGELOG.md)。当前版本 **v1.3.0**。

## 功能

| 功能 | 说明 |
|------|------|
| 桌面小组件 | **2×2** 与 **2×1** 两种尺寸，各自独立可选；点「＋记录」直接跳转录入 |
| 智能预测 | 按历史记录算平均周期，预测下次经期、排卵日、易孕窗口 |
| **点日期记录** | 点日历上任意一天，下方弹出抽屉，选「这天来了」或「这天走了」 |
| **症状记录** | 每次经期可记录痛感（不痛/轻微/明显/严重）、9 类症状标签与备注 |
| **症状规律** | 自动统计最近 6 次，反复出现的症状会提示；两次以上严重痛经会建议就医 |
| **备份与恢复** | 导出一份可读的 JSON 备份，换手机或重装后「合并」回来；**更新版本不再怕丢数据** |
| **自动重算** | 一标「来了／走了」立刻按新数据重算周期、排卵日与下次经期 |
| 日历视图 | 月历按参考配色标记：经期／预测经期／排卵期／排卵日，今天为金色圆环 |
| 历史记录 | 增删记录，**所有**历史经期都会在日历上标出；进行中的记录带小圆点 |
| 记录经期 | 也保留**滚轮选择日期**（年/月/日三列 + 持续天数）的录入方式 |
| 自动刷新 | 本地零点精确闹钟刷新（WorkManager 每 30 分钟兜底）；开机/改时间自动重排 |
| 隐私 | 无网络权限，数据仅存本机 SQLite |

## 日历配色

| 标记 | 颜色 |
|------|------|
| 经期 | 暖橘实心圆 + 白字 |
| 预测经期 | 浅粉圆 + 深粉字 |
| 排卵期 | 天蓝圆 + 白字 |
| 排卵日 | 淡紫圆 + 深紫字 |
| 今天 | 金色圆环（**叠加**在当天标记之上，不覆盖） |

「今天」是圆环而非填充，所以「今天是经期第 3 天」能同时表达两件事。

## 症状记录

每次经期可以记录：**痛感**（不痛／轻微／明显／严重）、**9 类症状标签**（痛经、腰酸、头痛、情绪波动、乏力、乳房胀痛、恶心、失眠、食欲变化）、**自由备注**。

入口有两处：点日历上属于该经期的任意一天，抽屉里有「记录这次经期的症状」；或直接点历史记录里的那一行。

标签是**固定目录**而不是自由文本。这一点是有意的：症状记录的全部价值在于跨月对比，而对比成立的前提是标签每次都一样。自由文本会把「腰酸」和「腰有点酸」记成两件事，规律就永远浮现不出来。

**规律统计**只看最近 6 次经期（`SymptomAnalyzer.SAMPLE_SIZE`）。两年前偶尔出现一次的症状不是规律，把它平均进来只会淹没当下的信号。反复出现的症状会提示「最近 N 次里有 M 次…」；若最近有 2 次以上痛感严重，会额外提示就医评估——这条记录可以直接带去给医生看。

## 备份与恢复

页面底部「备份与恢复」两个按钮：

- **导出备份**：写出一份可读的 JSON（经期记录 + 全部症状），存到你选的位置。文件名形如 `经期助手备份-2026-12-23.json`。
- **从备份恢复**：选一份备份文件读回来。**恢复是合并**（按开始日覆盖同一天的记录），不会先清空现有数据，所以选错文件也不会把手上的记录抹掉。

JSON 里是纯数据，没有压缩、没有加密，用记事本就能打开看。格式带 `format` 与 `formatVersion` 字段，未来改结构可以据此区分；读到不是本应用备份的 JSON 会直接提示「这不是经期助手的备份文件」，不会动数据。

另有一层系统级兜底：`backup_rules.xml` 与 `data_extraction_rules.xml` 显式包含 `period_store.db`，系统云备份 / 换机迁移时把这个库一起带走。不过系统备份各家 ROM 做得参差不齐，**要保险还是手动导一份 JSON 放在自己选的地方**。

## 安装与升级

**以后升级直接覆盖装**，保留全部记录，不用先卸载。

为此，所有版本的安装包必须用**同一张签名证书**。Android 只认「同包名 + 同签名」才算同一个应用；签名一换，系统就会要求先卸载旧版（卸载即清数据）。

- 签名配置在仓库根目录的 `keystore.properties`（**不提交**，密钥文件本身也在仓库外）。
- 缺这个文件时构建会退回 debug 签名（CI 上就是这样），产物能装，但与正式包**签名不同**，不能互相覆盖。
- 密钥丢了，未来的版本就再也装不上现有的安装包（只能卸载重装）。密钥要另存一份。

**历史遗留**：最初的 v1.0.0 用的是另一张 debug 证书，那张证书已经找不到了，所以它到后续版本的那一次必须卸载旧版再装。而 v1.0.0 还没有备份功能，数据只能靠系统备份或 adb 取库。**从 v1.1.0 起（含 v1.2.0）到 v1.3.0 都是同一张证书**，直接覆盖安装即可，不用卸载。

## 预测逻辑

记录用**开始日 + 结束日**两个日期，结束日为空表示"这次还没走"。这个区分是有意义的：只标了开始的经期不能按半截天数计入平均。

平均周期取相邻两次经期开始日的间隔，**只采纳 21–45 天的区间**，把明显异常的长间隔（例如 91 天）排除，避免一次漏记就带偏后续所有预测。记录不足两条时使用 28 天默认值。

**近期周期权重更高**（比值 0.8 的几何衰减）：身体的周期会漂移，半年前的记录不该和上个月一样算。三个间隔 40/40/24 的话，简单平均是 35，加权后是 31。

排卵日 = 上次经期开始日 + (平均周期 − 14)；易孕期 = 排卵日前 5 天至后 1 天。

两个边界情况按"宁可提示、不要瞎猜"处理：

- **逾期未至**：预告日期已过但没新记录时，显示「已推迟 N 天」，不再把过去的日期当未来。
- **忘了标结束**：一次经期超过 10 天仍未标结束，日历不再把它一路染到今天（会让整月变红、并显示"第 36 天"），改为提示「上次经期没标结束」，等用户补上结束日再算。

## 在 GitHub Actions 上编译（无需本地环境）

1. 在 GitHub 新建仓库（**不要**勾选 README/.gitignore/license）
2. 把本目录下的文件上传到仓库（网页拖拽，或用 git）
3. 进 **Actions** 标签页，允许工作流运行
4. 绿色的 **Build CI APK** 跑完 → 底部 **Artifacts** 下载 `app-debug-apk.zip`
5. 解压出 `app-debug.apk`，传到手机安装

首次编译约 3–5 分钟，之后走缓存会快很多。

> **注意**：CI 上没有你的签名密钥，这里产出的 APK 是**临时 debug 签名**，与正式发布包**不能互相覆盖安装**。它只用来验证「代码能编过」，别拿它当正式版发给别人——对方装上后，将来装正式版还得卸载一次。要能直接升级正式版，请在本地用 `keystore.properties` 构建 `assembleRelease`。

## 本地编译

需要 JDK 17 与 Android SDK（platform 34、build-tools 34.0.0），然后：

```bash
gradle assembleDebug
# 产物：app/build/outputs/apk/debug/app-debug.apk
```

`local.properties` 指向本机 SDK 路径，不应提交。

**要出能覆盖升级的正式包**，在仓库根目录放一份 `keystore.properties`（不要提交）再构建 release：

```properties
storeFile=/path/to/your-key.jks
storePassword=…
keyAlias=…
keyPassword=…
```

```bash
gradle assembleRelease
# 产物：app/build/outputs/apk/release/app-release.apk
```

没有这个文件时 release 会退回 debug 签名，仍然能装，但与已有安装签名不匹配。

## 项目结构

```
period-widget-native/
├── .github/workflows/build.yml     CI：编译并上传 APK
├── app/src/main/
│   ├── java/com/example/periodwidget/
│   │   ├── CycleCalculator.kt      预测算法 + 每日归类（纯函数，可单测）
│   │   ├── Symptoms.kt             症状目录、痛感等级、规律统计（纯函数，可单测）
│   │   ├── DataExport.kt           备份文件的编码/解码（纯函数，可单测）
│   │   ├── CalendarPalette.kt      日历配色（App 与小组件共用）
│   │   ├── PeriodEntity.kt         记录数据类
│   │   ├── PeriodStore.kt          SQLite 存储（含迁移与降级处理）
│   │   ├── PeriodRepository.kt     数据访问 + ViewModel
│   │   ├── PeriodWidgetProvider.kt 两种尺寸的宿主回调
│   │   ├── WidgetRenderer.kt       按尺寸渲染 RemoteViews
│   │   ├── WidgetUpdateWorker.kt   后台读取并刷新两种小组件
│   │   ├── WidgetStyle.kt          状态 → 图标/颜色映射
│   │   ├── BootReceiver.kt         开机/更新/改时区后恢复刷新任务
│   │   ├── WidgetAlarmScheduler.kt 本地零点精确闹钟（刷新 + 次日重排）
│   │   └── MainActivity.kt         Compose 记录界面（日历 + 底部抽屉 + 症状编辑）
│   ├── test/java/.../
│   │   ├── CycleCalculatorTest.kt  预测算法单测（17 条）
│   │   ├── SymptomsTest.kt         症状存储与规律统计单测（13 条）
│   │   └── DataExportTest.kt       备份编码/解码与容错单测（9 条）
│   └── res/                        小组件布局、图标、颜色、文案
├── build.gradle.kts
├── settings.gradle.kts
└── gradle.properties
```

## 技术选型说明

- **AGP 8.5.2 + Gradle 8.9**：AGP 8.5 要求 Gradle ≥ 8.7，8.9 是验证过的组合。
- **不用 Room / kapt**：只有一张表，手写 `SQLiteOpenHelper` 即可。Room 会引入注解处理器，而 `kotlin-kapt` 在根 `plugins {}` 块里声明版本会因缺少 plugin marker 而解析失败，属于纯增加的构建风险。
- **WorkManager 承载刷新**：`AppWidgetProvider.onUpdate` 跑在主线程，不能读数据库，因此只负责调度，渲染放到 `WidgetUpdateWorker` 的 IO 线程。
- **零点精确闹钟**：小组件的文案依赖「今天」，跨天后必须重算。WorkManager 会被 Doze/省电/国产后台策略推迟，只靠它会出现「不打开软件小组件就不更新」。因此用 `AlarmManager` 在本地零点 05 秒精确触发一次刷新，并在触发后自动排下一天；`USE_EXACT_ALARM` 让窗口为 0（拿不到权限时退回不精确闹钟，一小时窗口内仍会刷）。
- **RemoteViews 只为白名单里的控件**：`android.widget.Space` 和 `android.view.View` 都会抛 `Class not allowed to be inflated`，启动器随即显示「Can't load widget」。分组之间要撑开高度，用空的 `LinearLayout` 配 `layout_weight`。
- **日期存 ISO 字符串而非时间戳**：经期是「日历日」而非「时刻」，用文本存储可避免时区变化导致的日期偏移，删除也能按开始日精确匹配。
- **症状单独一张表**：`periods` 在点「来了」的瞬间就写好了，症状往往事后补填。分表意味着记录症状不必重写经期行，删除经期时连带删症状即可。表以 `start_date` 为主键，与经期用日期关联，不引入第二套 ID。
- **必须实现 `onDowngrade`**：`SQLiteOpenHelper` 默认在降级时抛 `Can't downgrade database from version N to M`，装旧版覆盖新版会直接 FATAL 崩溃。本项目所有迁移都是加法，新 schema 是旧代码的超集，因此 `onDowngrade` 留空即可，回滚不丢数据。
- **读列要容忍缺失**：用 `getColumnIndex` + 判负兜底，而不是 `getColumnIndexOrThrow`；读写可选表用 `try/catch` 兜 `SQLiteException`。缺列或缺表只当作「还没记录」，不让整个历史读不出来。
- **备份是纯 JSON 而不是数据库文件**：直接拷 `period_store.db` 看着更省事，但库的 schema 会随版本演进，把旧库塞回新版本等于跨版本迁移，出错就是数据损坏。JSON 是「数据」而不是「存储格式」，schema 变了它也能读——解码器逐字段容忍，缺字段用默认值。也方便用户自己看一眼里面是什么。
- **备份是合并而非覆盖**：「从备份恢复」听起来像替换，但替换意味着一次误选文件就能抹掉全部记录。按开始日 upsert，备份里有的更新、没有的保留，最坏结果只是多几条旧记录。
- **签名必须固定**：Android 用「包名 + 签名」认定应用身份，证书一换就要求卸载旧版（即删数据）。早期几版各用各的 debug 证书，导致每次升级都像换了个应用。现在签名配置放在 `keystore.properties`（不提交、密钥文件在仓库外），缺文件时退回 debug 签名，CI 产物与正式包不能互相覆盖——这是有意接受的折中：密钥不进仓库。
- **APK 体积**：debug 包 15.5 MB，release 包约 1 MB。差别来自两件事——开启 R8 + `shrinkResources`，以及不依赖 `material-icons-extended`（它含数千个矢量图标，而这里只用 4 个，已改用 `material-icons-core` 自带的 `DateRange` / `KeyboardArrowLeft` / `KeyboardArrowRight` / `Add`）。同时去掉了 `appcompat` 依赖，主题改用平台 `android:Theme.Material.Light.NoActionBar`。
