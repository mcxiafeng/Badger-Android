# Badger NFC Exchange Protocol v1

本规范定义一次 ISO-DEP 射频激活内的单向读取或双向名片交换。主动方从「我的名片」发起 ReaderMode。等待方开启「碰一碰分享」并保持 HCE。普通 NFC 读卡器可选择标准 NDEF 应用并读取当前所选平台的一条 URI。

## 应用及指令

| 应用 | AID |
| --- | --- |
| Badger 私有应用 | `F04241444701` |
| NFC Forum Type 4 NDEF 应用 | `D2760000850101` |

命令使用短 APDU。SELECT 使用 `00 A4 04 00 Lc AID [00]`。私有指令使用 `CLA=80`、`P2=00`，状态字附在响应数据末尾。表内 `Le=00` 表示短 APDU 允许的最大响应数据长度。

| 指令 | INS | P1 | 命令数据与长度 | 成功响应数据 |
| --- | --- | --- | --- | --- |
| GET_CAPABILITIES | `CB` | `00` | 只有 `Le=00` | 13 字节能力描述 |
| GET_CAPABILITIES 扩展 | `CB` | `01` | 只有 `Le=00` | 13 字节能力描述，附 16 字节接收端标识 |
| GET_PROFILE | `CA` | `00` | 只有 `Le=00` | UTF-8 名片 JSON |
| PUT_PROFILE 旧版 | `DA` | `00` | `Lc` 加原有 UTF-8 名片 JSON | 空 |
| PUT_PROFILE v1 | `DA` | `01` | `Lc` 加 16 字节 UUID，再接 UTF-8 名片 JSON | 空 |

能力响应依次包含 7 字节 ASCII `badger1`、主版本 `01`、次版本 `00`、能力位、名片状态、两字节大端 JSON 上限 `00 DC`。能力位 0 表示可提供资料，位 1 表示可接收，其他位保留并由 v1.0 发送端置零。名片状态 `00` 表示未准备，`01` 表示已准备。即使未准备名片，只要共享服务开启，私有 SELECT 和能力查询仍可成功，接受名片的能力独立判断。

v1 的 JSON 上限是 220 字节，16 字节 ID 额外计入短 APDU 传输预算。JSON 延续 `magic`、`name`、`bio`、`url`，要求非空姓名或 HTTPS 链接。超长时优先保留可传递的姓名及链接，按实际 UTF-8 序列化后的字节数检查上限。Reader 同时遵守对端声明以及本机 `IsoDep.maxTransceiveLength`。双向交换为 SELECT、GET_CAPABILITIES、GET_PROFILE、PUT_PROFILE。任一方向缺少资料或能力时，其余可用方向仍可完成。

| 状态字 | 含义 |
| --- | --- |
| `9000` | 命令成功。PUT 表示待确认资料已持久化或该笔已被接收 |
| `6700` | 长度错误 |
| `6985` | 当前条件不允许，或持久化失败 |
| `6A80` | 载荷无法解析，或 ID 与已记录载荷不符 |
| `6A82` | 应用或文件不可用 |
| `6A86` | P1/P2 不支持 |
| `6D00` | INS 不支持 |
| `6E00` | CLA 不支持 |

## 互操作和结果

新 Reader 只在 CB 明确返回 `6D00` 时进入旧版 GET/PUT 路径，并先校验旧版 JSON。旧 Reader 仍可直接发送旧版 CA/DA。私有应用不可用或主版本不兼容时，Reader 可以在原 `IsoDep` 连接上尝试标准 NDEF。APDU 超时或射频离场归为通信失败。GET 已拿到有效资料后，PUT 被拒仍应保留该资料。发送 PUT 后未获得回执时显示交付结果未知。

每次新交换生成随机 UUID。v1 Reader 发送 PUT 前保存 ID 和实际发送的名片。Reader 默认请求带接收端标识的能力响应，收到 `6A86` 时可请求基础能力。接收端标识在安装及账号空间内稳定，只用于比对重试目标。用户明确重试时，接收端标识一致才直接重发上次 PUT。重试沿用同一 ID 和载荷，跳过已完成的 GET。仅支持基础能力的设备可以交换，断链后由用户另起一笔。卡端按账号持久化待确认资料及接收记录，同 ID 同载荷返回原有成功，即使此时关闭接收新名片。同 ID 对应不同载荷时拒绝。收到资料、对端确认交付、用户保存为联系人分别呈现。双方各自在本机确认保存。旧版全局快照和待收记录缺少账号归属，保留原数据，各账号在升级后重新开启共享。v1.0 使用 PUT 回执，无额外提交指令。

接收端标识提供重试匹配，通信本身不提供身份认证。

## 标准 Type 4

标准应用只提供只读 NDEF 文件。Capability Container 的 `MLe=003B`，READ BINARY 的数据区最多 59 字节，状态字另计。`MLc=003B`，写权限为 `FF`。NDEF 文件 `E104` 容量为 1024 字节，含两字节大端 `NLEN`。Reader 首次读取 CC 的 15 字节基础区，从中解析 MLe 和可读 NDEF File Control TLV，按 MLe 分段，从 NDEF 文件偏移 2 开始读取消息正文。实体标签写入继续使用独立的通用 NFC 技术配置。

## 验收

协议测试覆盖新旧交叉读取、能力与名片状态独立、长度和状态码、同一 ID 重试、射频异常结果分类、Type 4 偏移和分段。设备验收覆盖 OPPO、小米 HyperOS 和第三款 Android，其中双向交换及标准 NDEF 各连续验证 50 次，另外复核普通系统读卡、NFC Tools、服务重建和取消后立刻重试。协议测试和构建结果分别记录，射频兼容性以实际设备和日志为准。

[Android HCE](https://developer.android.com/develop/connectivity/nfc/hce) · [NFC Forum Type 4 Tag](https://nfc-forum.org/build/specifications/type-4-tag-specification/) · [Nordic CC 字段说明](https://github.com/nrfconnect/sdk-nrf/blob/main/include/nfc/t4t/cc_file.h)
