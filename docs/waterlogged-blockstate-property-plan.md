# WorldEdit 1.12 方块状态属性适配方案

日期：2026-12-09

## 范围与结论

只读检查 `E:\WorldEdit\we` 的 core 和 Forge 代码，并对照同一仓库已有的 `7.0.0` 标签。当前检出为 `4fdf351e`（`6.1-297-g4fdf351e`）；WorldEdit 6.1.11 运行日志与此版本线一致。WorldEdit 工作区检查时干净，没有修改其源码。

若要支持 `//set minecraft:trapdoor[waterlogged=true]`，以及通过 `//copy`、`//paste`、`//stack` 原样传递属性，应该让该属性作为 BlockState 的一部分贯穿 core、clipboard 和 Forge 适配层。把 data 范围从 15 扩大不能表达这套状态，也会破坏旧格式假设。

## 当前 6.1 源码行为

- `worldedit-core/.../blocks/BaseBlock.java` 以 block ID、data 和可选 TileEntity NBT 表示方块；`MAX_DATA` 是 15。复制构造、`equals`、`equalsFuzzy` 和 `hashCode` 也只比较 ID/data。
- `worldedit-core/.../extension/factory/DefaultBlockParser.java` 解析旧式 ID/data，并拒绝大于 15 的 data；没有 `[name=value]` 方块属性语法。
- `BlockArrayClipboard` 以 `BaseBlock[][][]` 保存剪贴板，写入和读取时调用 `new BaseBlock(block)`。`ExtentBlockCopy` 从源 `Extent` 取 `BaseBlock` 并写到目标；`BlockTransformExtent` 也复制 `BaseBlock` 后再应用变换。因此扩展属性必须进入 `BaseBlock` 的复制与相等语义，才能随这些路径流转。
- Forge 的 `ForgeWorld#getBlock` 将原生 `IBlockState` 压成 `getMetaFromState`；`setBlock` 再用 `getStateFromMeta` 重建原生状态。WorldEdit 当前不会自动看到 Waterlogged 添加到原生 `BlockStateContainer` 的 `waterlogged` 属性。
- MCEdit `.schematic` 的 `SchematicWriter` 只写 `Blocks` 与 `Data` 数组及 TileEntity NBT。新增状态属性必须有兼容的可选序列化区，不能依赖 4-bit `Data`。

## 7.0.0 可参考的结构

- Core 增加 `BlockStateHolder`，`BaseBlock` 保存 immutable `BlockState`，BlockState 中有属性和值的映射。
- `DefaultBlockParser` 解析 `[property=value,...]`，通过 BlockType 的属性定义验证属性和值，再生成对应的 BaseBlock。
- `BlockArrayClipboard` 仍保存 BaseBlock，但此时 BaseBlock 已携带属性，所以 copy、paste 和 stack 使用统一的状态表示。
- Forge `ForgeAdapter` 双向转换 WorldEdit `BlockState` 与原生 `IBlockState`：按属性名在原生状态容器中查找 property，再将已解析的 typed value 应用到状态；读取时将原生属性转换回 WorldEdit 状态。
- Forge `ForgeWorld#getBlock` 与 `setBlock` 经由 adapter 转换，而不是把方块状态仅压缩成 metadata。

## 建议修改顺序

### 1. Core 状态模型

以 7.0.0 的 `BlockStateHolder` / `BlockState` 为蓝本，为 6.1 的 BaseBlock 增加可选的属性映射，并保留现有 ID/data 构造器和方法供旧调用继续使用。新增属性采用方块属性名和规范化文本值作为跨 core/Forge 边界的表达，再由 Forge 层解析成 Minecraft 对应的 `IProperty` 类型。

扩展 `BaseBlock` 的复制构造、hash/equality、clone、TileEntity NBT 变换路径和历史记录语义。特别注意 `ExtentBlockCopy.transformNbtData` 在转换朝向后会重新构造 BaseBlock；该分支也必须保留新增的属性映射。

### 2. Core 输入解析

修改 `DefaultBlockParser` 接受 `block_id[property=value,...]`。解析后将属性映射放入 BaseBlock；非法属性名或值应报明确的输入错误。旧式 `block_id:data` 继续沿用并映射成原生 metadata 状态。未写出的属性使用 legacy metadata 对应状态的默认值。

这样 `PatternParser`、`BlockPattern` 和 `EditSession#setBlock(Pattern)` 可以继续使用现有模式调用链，属性不会在 pattern 到 BaseBlock 的转换中丢失。

### 3. Forge 状态映射

在 Forge adapter（或当前 6.1 `ForgeWorld` 中抽出的 adapter helper）实现双向转换：

- 读取：将原生 `IBlockState` 的属性映射存入 WorldEdit BaseBlock，同时保留兼容旧调用的 ID/data。
- 写入：先由 ID/data 构造原生基础状态，再按属性名查找该 block 的 `BlockStateContainer` property，解析合法值并逐项 `with` 到状态。
- 属性不存在或值无效时应返回 WorldEdit 可见的写入失败/解析错误，避免静默写入错误状态。

对 `waterlogged=true`，写入原生状态后仍要经过 Waterlogged 已有的 Chunk 状态钩子，使 `FFDStoredFluidStates` 和 `FFDFluidloggedData` 同步建立；写入 `false` 时应清除两份独立流体记录。WorldEdit Forge 层不应复制实现 Waterlogged 的持久化逻辑。

### 4. Clipboard、变换和 `//stack`

剪贴板已经以 BaseBlock 为单元，属性映射进入 BaseBlock 并保证 `new BaseBlock(block)` 完整复制后，`ExtentBlockCopy`、clipboard 和 EditSession 的重排队列就能沿用现有结构。

审查所有重新构造 BaseBlock 的位置，包括 `BlockTransformExtent`、`ExtentBlockCopy.transformNbtData`、剪贴板读写和历史记录。属性映射应随方块变换保留；若属性值本身表达方向，则由变换 adapter 决定是否旋转，`waterlogged` 本身保持不变。

### 5. Schematic

MCEdit `.schematic` 仍输出原有 `Blocks`/`Data`，并增加可选的 WorldEdit 扩展根标签保存相对坐标和属性映射。Reader 在创建 clipboard 后恢复这些属性。旧软件忽略新标签时仍能读出普通方块；WorldEdit 读回时恢复扩展属性。

对未来 Sponge `.schem`，使用 palette state 字符串/属性映射承载 BlockState；这是独立于 MCEdit 旧数组的格式实现，不应把 MCEdit 扩展误称为 Sponge 支持。

## 验收边界

源代码修改完成后，应分别验证 parser 的 true/false/默认值、Forge 原生状态双向转换、clipboard 的 copy/paste/stack 和方向变换、MCEdit schematic 保存/加载、legacy `id:data` 兼容，以及拒绝不支持属性的错误行为。运行时还需用 Waterlogged 日志确认写入 true 时两份流体记录同时创建，写入 false 时同时删除。

本文件是源码修改方案；本次没有修改 WorldEdit 的 core、Forge 或 Waterlogged 代码，也没有运行客户端或验证游戏行为。
