# Badger NFC Exchange Protocol v1

发送方点一次首页名片，在限时窗口内发布当前名片。标准 NDEF 首条是平台 HTTPS URI，其后是 Badger 通告。只有姓名的名片仍可发送通告和名片。接收方开启「在首页接收名片」并停在 Badger 首页时，首页使用 ReaderMode 发现 ISO-DEP 标签并直接选择私有 AID。对方允许接收且本机开启「允许回传名片」时，接收方回传。普通设备通过系统读取 URI。离开首页、切换平台或超时会停止发送。

## 应用及指令

| 应用 | AID |
| --- | --- |
| Badger 私有应用 | `F04241444701` |
| NFC Forum Type 4 NDEF 应用 | `D2760000850101` |

命令使用短 APDU。SELECT 使用 `00 A4 04 00 Lc AID [00]`。私有指令使用 `CLA=80`、`P2=00`，状态字附在响应数据末尾。表内 `Le=00` 表示短 APDU 允许的最大响应数据长度。

| 指令 | INS | P1 | 命令数据与长度 | 成功响应数据 |
| --- | --- | --- | --- | --- |
| GET_CAPABILITIES | `CB` | `01` | 只有 `Le=00` | 29 字节能力描述，含 16 字节接收端标识 |
| GET_PROFILE | `CA` | `00` | 只有 `Le=00` | UTF-8 名片 JSON |
| PUT_PROFILE | `DA` | `01` | `Lc` 加 16 字节 UUID，再接 UTF-8 名片 JSON | 空 |

能力响应依次包含 7 字节 ASCII `badger1`、主版本 `01`、次版本 `00`、能力位、名片状态、两字节大端 JSON 上限 `00 DC`，以及 16 字节接收端标识。能力位 0 表示可提供资料，位 1 表示可接收，其他位保留并由 v1.0 发送端置零。名片状态 `00` 表示未准备，`01` 表示已准备。即使未准备名片，只要共享服务开启，私有 SELECT 和能力查询仍可成功，接受名片的能力独立判断。

v1 的 JSON 上限是 220 字节，16 字节 ID 额外计入短 APDU 传输预算。JSON 延续 `magic`、`name`、`bio`、`url`，要求非空姓名或 HTTPS 链接。超长时优先保留可传递的姓名及链接，按实际 UTF-8 序列化后的字节数检查上限。Reader 同时遵守对端声明以及本机 `IsoDep.maxTransceiveLength`。双向交换为 SELECT、GET_CAPABILITIES、GET_PROFILE、PUT_PROFILE。任一方向缺少资料或能力时，其余可用方向仍可完成。

| 状态字 | 含义 |
| --- | --- |
| `9000` | 命令成功。PUT 表示待确认资料已持久化或该笔已被接收 |
| `6700` | 长度错误 |
| `6985` | 当前条件不允许，或持久化失败 |
| `6A80` | 载荷无法解析，或 ID 与已记录载荷不符 |
| `6A82` | 应用或文件不可用 |
| `6A86` | P1/P2 不支持 |
| `6B00` | P1/P2 超出文件边界 |
| `6D00` | INS 不支持 |
| `6E00` | CLA 不支持 |

## 交换结果

接收方先把读到的名片写入待确认队列，再按授权回传。`9000` 表示回传已被接收；未收到回执则提示送达未确认，已经收到的名片仍可保存。再次贴靠使用新的交换 ID，接收端继续按资料和对端标识合并重复收件。卡端按账号存放待确认名片和入站回执。回执的同一 ID、同一载荷返回成功；同一 ID 对应不同载荷返回拒绝。对端标识用于识别重复名片，NFC 和应用协议本身不提供身份认证。

## 标准 Type 4

标准应用只提供只读 NDEF 文件。Capability Container 的 `MLe=003B`，READ BINARY 的数据区最多 59 字节，状态字另计。`MLc=003B`，写权限为 `FF`。NDEF 文件 `E104` 默认容量为 1024 字节，含两字节大端 `NLEN`。点卡发送时，长链接与通告同时存在，CC 会公布实际需要的容量（最多 1088 字节）。未安装 Badger 的手机按系统能力读取标准 NDEF。Badger 首页接收时使用 `FLAG_READER_SKIP_NDEF_CHECK`。遇到非 ISO-DEP 标签或私有应用选择被拒绝时，首页切换为带系统 NDEF 检查的 ReaderMode，提示用户按需移开重贴，并预览标签内容。关闭「在首页接收名片」时，首页直接使用普通标签预览模式。

点卡发送会释放首页 ReaderMode。Android 15 及以上请求停止轮询并保留监听，较低版本保留系统默认射频配置，并以前台分发接收本机意外读到的标签。实体写卡取得独占权时关闭首页会话；写卡释放后，首页按当前状态重新申请模式。

## 实机记录（2026-12-02，已知问题/待真机）

> 以下两节为当时的实机日志记录；小米侧 `SecurityException` 与文末「需真机」清单仍属待复核的已知问题。

### ColorOS

- **真机日志，2026-12-02。** 02:48:48 和 02:49:53，ColorOS 收到关闭轮询的请求后记录 `Not updating discovery parameters, tag connected`。开始发送时先分开两部手机，看到发送提示后再贴近。应用日志中的发现配置请求表示已调用系统 API，控制器实际角色以系统射频日志为准。
- **真机日志，2026-12-02。** 02:49:06 和 02:49:12，本机进入 NFC-A 监听并由 Badger 返回完整的 66 字节 NDEF。02:48:38 读到的空 NDEF 使用另一组 CC 参数，卡端来源未确定。

## 小米 Android 17 实机记录

- **真机日志，2026-12-02。** 小米侧 Debug 构建 `20261201.191439.bb5a91c.dirty` 在 02:55:52 等多次进入首页时，查询 NFC 标签分发偏好触发 `SecurityException`，要求 `WRITE_SECURE_SETTINGS`。旧实现将查询异常当成拒绝，跳过前台分发。小米侧导出没有覆盖 ColorOS 侧 02:49:06 和 02:49:12 的两次贴靠，且该构建仍记录了主动交换 `ReaderMode`。
- **旧版代码（`f450efb`）。** 首页前台分发依赖 `isTagIntentAllowed()` 查询结果；查询出现权限异常时仍尝试注册。当前首页的接收入口使用 ReaderCallback。
- **需真机。** 两端使用同一构建并对齐时间。只在一端发起发送，另一端停在首页，依次核对 ReaderCallback、私有 SELECT、收件持久化和按授权返回的回执，然后互换方向。iPhone 系统、Android 系统、NFC Tools 的标准 NDEF 读取单独记录。

## 验收

协议测试覆盖标准 NDEF 读取后继续私有交换、接收与回传权限、长度和状态码、入站去重、送达未确认，以及 Type 4 偏移和分段。设备验收覆盖 OPPO、小米 HyperOS 和第三款 Android，其中双向交换及标准 NDEF 各连续验证 50 次，另外复核普通系统读卡、NFC Tools、服务重建和取消后立刻重试。协议测试和构建结果分别记录，射频兼容性以实际设备和日志为准。

[Android HCE](https://developer.android.com/develop/connectivity/nfc/hce) · [NFC Forum Type 4 Tag](https://nfc-forum.org/build/specifications/type-4-tag-specification/) · [Nordic CC 字段说明](https://github.com/nrfconnect/sdk-nrf/blob/main/include/nfc/t4t/cc_file.h)
