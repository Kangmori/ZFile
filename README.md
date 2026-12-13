# ZFile

[English](README.en.md) | **简体中文**

面向 **Android 17（API 37）** 从零编写的文件管理器与压缩工具。

- **minSdk 24 · targetSdk 37 · compileSdk 37 · arm64-v8a**
- 没有 Kotlin、没有 Compose——纯 Java + View 体系，APK 小、冷启动快
- **自带权限后端**：不需要 root，支持官方 Shizuku SDK

---

## 功能

### 文件浏览

| | |
|---|---|
| 导航 | 上级箭头、系统返回、可点击面包屑、跳转到路径、存储列表（内置 / SD 卡 / `/` / `/data` · `/system` 视权限而定） |
| 手势 | **点整行** = 打开 · **点图标** = 多选 · **长按** = 该项的操作面板 |
| 选择 | 底部操作栏：复制 / 剪切 / 删除 / 重命名 / 更多（全选、反选、属性、解压、打开方式） |
| 视图 | 详细 / 紧凑 / 网格，扩展名色块，按名称 / 大小 / 日期 / 类型排序，隐藏文件开关 |
| 文件夹行 | 显示子项数量，空目录显示「空的」 |
| 收藏 | 底部收藏胶囊 + 最近访问 |
| 缩略图 | 图片、视频首帧、APK 图标，内存 LRU 缓存 |

### 沙箱外路径

`/Android/data`、`/Android/obb`、`/data`、`/system` 即使有 `MANAGE_EXTERNAL_STORAGE` 也读不到。
有可用提权时 ZFile 走特权 shell 读写这些路径；没有时明确告知，而不是假装目录是空的。

### 压缩

| 格式 | 解压 | 压缩 | 说明 |
|---|---|---|---|
| 7z | ✅ | ✅ | 原生 7-Zip，AES 密码，`-mhe` 文件名加密 |
| zip / jar / apk / epub | ✅ | ✅ | 流式 + zip4j 的 AES |
| rar / rar5，含分卷 | ✅ | — | 原生 7-Zip |
| tar、tar.gz/bz2/xz/lz4/zst | ✅ | 仅 tar | |
| gz / bz2 / xz / lz4 / zst | ✅ | gz/bz2/xz 可写 | 单文件流 |
| ar / deb、cpio | ✅ | — | |

- 先预览再解压；压缩包里的压缩包可以直接点进去
- 选择性解压（挑条目）、解到当前目录或指定子目录、跳过/覆盖策略、需要时再问密码
- 打开包内单个条目时有确定进度
- 解压路径统一做 canonical 校验，防 zip-slip

### 搜索

三种引擎，点第一个胶囊循环：

| 引擎 | 用的东西 | 覆盖 | 实测 |
|---|---|---|---|
| 🗂 **本地索引** | 自建 SQLite + FTS4 | 全盘，含 `Android/data` 这类私有目录 | 5–9 ms |
| ⚡ **系统媒体索引** | MediaStore | 系统索引过的文件 | 毫秒 |
| 🐢 **遍历磁盘** | 实时遍历 | 永远最新，不用建库 | 秒级 |

- 边扫边出结果；改查询或离开页面立刻停止
- 类型胶囊：文件夹 / APK / 压缩包 / 图片视频 / 文档
- 状态行显示索引年龄：`索引更新于 3 小时前`

### 索引

一张元数据表加一张 FTS4 表，用同一个 id 关联：

```
t   (id, path, name, lname, dir, size, mtime, gen)
fts (tok)                    -- 内容表，token = 文件名 + 中文二元组
```

- **中文能搜到**：`unicode61` 会把整串汉字当一个 token，所以额外写入二元组
  （`王子维课表` → `王子 子维 维课 课表`），查「课表」即可命中
- **查询**：ASCII 走前缀、中文走二元组短语，零命中时退回 `LIKE` 兜底
- **三种维护方式**：增量（FileObserver，秒级）、刷新（原地 upsert 并清理消失项，期间可查）、
  重建（清空重来）
- **前台服务**：建库有进度通知、可取消，切后台也不会被杀
- **实测**：15 604 目录 + 68 774 文件 → **71 261 行**，**56 秒**，**39 MB**
- 单线程、后台优先级、按目录分块遍历、每 2000 行提交一次事务

### 主页与分类

面包屑的第一项是 **主页**，它是一屏入口，不是文件夹：

```
音乐 · 文档 · 图片 · 视频 · 压缩包      系统媒体库（MediaStore）分类
内部存储 · 根目录 · Android/data        文件系统入口
```

入口卡片不接受文件操作（长按无反应、不会被选进多选），点进去之后就是**普通的文件夹视图**——
工具栏三个按钮、多选、复制剪切删除重命名、查看方式与排序、底栏容量全部照常。分类列表按
`LIMIT/OFFSET` 分页读取，不设条数上限。

### 界面结构

```
工具栏     ← 返回 · 标题（点开是收藏与常用位置）· 搜索 · 查看排序 · 三点
面包屑     存储 › sdcard › Download
状态栏     传输进度 / 索引构建 / 剪贴板，按优先级只显示一项，右侧带动作
列表       点整行打开，点图标多选，长按弹操作面板
底栏       条目统计 · 权限后端 · 剩余/总容量 · 回主文件夹
```

- **下拉三段式**：拉到 72 dp「松开刷新」，拉到 230 dp「继续保持… N 秒」，数满 3 秒变「松开更新索引」，中途上滑可逐级退回
- **剪贴板**：复制/剪切后右下角按钮变成竖三点，浮条显示待处理数量，可逐项查看、展开、移除；剪切中的行在列表里变淡
- **长按右下角按钮**直接把剪贴板压成压缩包，超过设定大小先确认

### 文本编辑器

点 `.txt .md .json .py .sh .java …`（60+ 扩展名，也支持 `Makefile`、`hosts` 这类无扩展名文件）
直接进编辑器：等宽字体、换行开关、实时字节数/行数、未保存标记与放弃确认。
写不进的路径自动走提权 shell 落盘。

### 安装包

`.apk` 可选系统安装器或 **Shizuku 静默安装**（含允许降级）；`.apks` / `.xapk` / `.apkm`
自动解包后 `pm install-multiple`。

### 外观

缩略图开关、类型色块开关、三种文件夹图标（实心 / 线性 / 双色）、Material You 动态取色、
浅色/深色/跟随系统、中英双语。

### 权限后端

在设置里三选一：

1. **无**——仅应用沙箱
2. **Root**——`su`，用 `su -c id` 探测
3. **Shizuku**——官方 `dev.rikka.shizuku:api` / `:provider` / `:aidl` SDK，
   以 binder 为唯一判据（`Shizuku.pingBinder()` + `checkSelfPermission()`），
   命令走 `IShizukuService.newProcess(...)` 包在 `ShizukuBinderWrapper` 里。
   没有手写 Parcel 事务，也没有包名白名单式的功能门禁。

---

## 构建

需要：

- JDK 17+（推荐 21）
- Android SDK，含 **platform 37** 与 build-tools 35+
- Gradle 8.14.7（仓库带 wrapper）

```bash
export ANDROID_HOME=/path/to/android-sdk      # 或写 local.properties 里的 sdk.dir
./gradlew :app:assembleRelease
```

产物在 `app/build/outputs/apk/release/`。

若你的平台目录叫 `android-37.0` 而不是 `android-37`，建个目录联接/软链即可。

### 原生 7-Zip 内核

`tools/build-7zip-android.ps1` 把官方 **7-Zip 26.06** 控制台（`7zz`）交叉编译成
`app/src/main/jniLibs/arm64-v8a/libp7zbin.so`：

```powershell
pwsh -File tools/build-7zip-android.ps1 -Abi arm64-v8a -SrcDir <7zip-src> -Verify
```

- 解析 7-Zip 自己的 makefile 拿到确切的编译单元列表，不依赖 GNU make 也能忠实还原官方构建
- NDK 路径既可直接给版本目录，也可给 `ndk/` 父目录（自动取最高版本）
- 静态 libc++/libc++abi、`max-page-size=16384`（Android 15+ 要求），不依赖 `libc++_shared.so`
- 产物是 PIE **可执行文件**，重命名为 `lib*.so` 以便落进 native library 目录——
  Android 10+ 唯一允许 `exec` 的地方

`archive/Native7z` 不做拷贝：直接从 `nativeLibraryDir/libp7zbin.so` 执行，
带上 `-w <filesDir>/tmp`（7-Zip 的 POSIX 构建默认写 `/tmp`，不可写），
并始终传 `-p` 以免卡在密码提示。

---

## 目录结构

```
app/src/main/java/com/zfile/app/
├── App.java                  应用、主题/语言、insets 辅助、诊断日志
├── Prefs.java                偏好设置
├── MainActivity.java         浏览、选择、文件操作、压缩对话框
├── SearchActivity.java       三种搜索引擎，结果流式展示
├── TextActivity.java         文本/脚本/代码编辑器
├── TextEditor.java           文本判定与路由
├── ArchiveActivity.java      压缩包预览、选择性解压、嵌套压缩包
├── SettingsActivity.java     主题 / 语言 / 权限 / 外观 / 索引
├── AboutActivity.java        版本与三方声明
├── FileItem.java, FileAdapter.java
├── archive/
│   ├── ArchiveEngine.java    格式路由、Java 侧读写
│   └── Native7z.java         7-Zip 后端（list / extract / compress）
├── index/
│   ├── FileIndex.java        SQLite + FTS4、查询
│   ├── Indexer.java          重建 / 刷新、分块遍历
│   ├── IndexService.java     前台服务 + 进度通知
│   ├── IndexWatcher.java     有上限的 FileObserver 集合、去抖更新
│   ├── IndexActivity.java    索引页：状态、年龄、刷新、重建、删除
│   └── CommonExt.java        常见扩展名白名单
├── install/ApkInstaller.java apk / apks / xapk 安装路径
├── media/Thumbs.java         图片、视频帧、APK 图标缩略图
├── fs/Fs.java                沙箱 ↔ 特权 shell 路由
└── shell/
    ├── Shell.java            后端契约
    ├── SuShell.java          su 后端
    ├── ShizukuShell.java     官方 Shizuku SDK 后端
    ├── ShizukuBinderState.java
    └── Privilege.java        统一入口，始终不在主线程
```

诊断日志在 `Android/data/com.zfile.app/files/zfile-diag.log`（超过 512 KB 轮转）：
启动、内核探测、权限探测、建库过程与耗时、索引查询及其走的路径。
建库时成功的 `find` 不记录，日志不会膨胀。

---

## 三方组件

| 组件 | 许可证 |
|---|---|
| 7-Zip（以 `libp7zbin.so` 形式内置，来自上游 26.06） | LGPL-2.1 + unRAR restriction |
| unRAR | RARLAB unRAR license |
| Apache Commons Compress | Apache-2.0 |
| zip4j | Apache-2.0 |
| junrar | UnRAR license |
| XZ for Java | 0BSD |
| aircompressor（zstd/lz4） | Apache-2.0 |
| Shizuku API | Apache-2.0 |
| AndroidX / Material Components | Apache-2.0 |

---

## 路线图

- 编辑器：查找替换、行号、编码识别（GBK）、语法高亮
- 搜索：结果关键词高亮
- 缩略图：磁盘缓存
- 超大目录：滚动细节优化
- 不支持写 rar（unRAR 许可限制）

## 许可证

本项目自身代码采用 MIT。内置的 7-Zip 二进制保持其上游许可证。
