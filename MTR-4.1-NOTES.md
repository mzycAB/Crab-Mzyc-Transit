# MTR 4.1 迁移要点（维护者笔记）

本工程是从 `Crab Mzyc Transit Fabric`（1.20.4 + MTR 4.0.5）移植到 **1.21.1 + MTR 4.1.0-beta.2** 的产物。
MTR 4.1 不是小版本升级，而是把整个兼容层删了，因此这次是「重写集成层」而不是「改依赖号」。

## 1. 包名整体上移一层

| MTR 4.0.5 | MTR 4.1 |
| --- | --- |
| `org.mtr.mod.block.*` | `org.mtr.block.*` |
| `org.mtr.mod.render.*` | `org.mtr.render.*` |
| `org.mtr.mod.client.*` | `org.mtr.client.*` |
| `org.mtr.mod.data.*` | `org.mtr.data.*` |
| `org.mtr.mod.config.*` | `org.mtr.config.*` |
| `org.mtr.mod.packet.*` | `org.mtr.packet.*` |
| `org.mtr.mod.Items` | `org.mtr.registry.Items` |

## 2. `org.mtr.mapping` 整层删除

MTR 4.0 用 `org.mtr.mapping.holder.*` 给每个原版类型套了一层（`.data` 取本体，`Direction.convert()` 互转）。
4.1 全部改回原版类型，于是：

| 4.0.5 | 4.1 |
| --- | --- |
| `holder.BlockPos` / `.data` | `net.minecraft.core.BlockPos` |
| `holder.World` | `net.minecraft.world.level.Level` |
| `holder.PlayerEntity` | `net.minecraft.world.entity.player.Player` |
| `holder.Direction` / `Direction.convert(x)` | `net.minecraft.core.Direction` |
| `holder.BlockState` / `.data` | `net.minecraft.world.level.block.state.BlockState` |
| `holder.Item` | `net.minecraft.world.item.Item` |
| `holder.BlockSettings` | `BlockBehaviour.Properties`（不再是「包一层」） |
| `holder.BlockView` | `BlockGetter` |
| `holder.ShapeContext` | `CollisionContext` |
| `holder.MutableText` | `MutableComponent` |
| `holder.TooltipContext` | `Item.TooltipContext` |
| `holder.VoxelShape` / `AABB` / `ActionResult` / `Hand` | 对应的原版类型 |
| `mapper.BlockEntityExtension#markDirty2` | `BlockEntity#setChanged` |
| `mapper.DirectionHelper.FACING` | `HorizontalDirectionalBlock.FACING` |

方块虚方法也从包装名改回原版名：

| 4.0.5 | 4.1 / 1.21.1 |
| --- | --- |
| `onUse2(...)` | `useItemOn(ItemStack, BlockState, Level, BlockPos, Player, InteractionHand, BlockHitResult)` → 返回 **`ItemInteractionResult`**（不是 `InteractionResult`） |
| `onBreak2(...)` | `playerWillDestroy(...)`，**返回 `BlockState`** |
| `onPlaced2(...)` | `setPlacedBy(...)` |
| `getOutlineShape2(...)` | `getShape(...)` |
| `getStateForNeighborUpdate2(...)` | `updateShape(...)` |
| `asItem2()` | `asItem()` |
| `markRemoved2()` | `setRemoved()` |
| `createBlockEntity(...)` | `newBlockEntity(...)`（`EntityBlock`） |
| `readCompoundTag / writeCompoundTag` | `loadAdditional / saveAdditional(CompoundTag, HolderLookup.Provider)` |

## 3. 1.21.1 自身的变化（与 MTR 无关，但同样会编译失败）

- `VertexConsumer` 换成新链式写法：`addVertex(matrix,x,y,z).setColor().setUv().setUv1().setLight().setNormal()`，
  **`endVertex()` 已删除**。
- `putBulkData(...)` 多一个 alpha 参数（在光贴图之前）。
- `Block#use` 拆成 `useItemOn`（手上有物品）与 `useWithoutItem`（空手）。
- `ResourceLocation` 构造改 `ResourceLocation.fromNamespaceAndPath(a, b)` / `ResourceLocation.parse(s)`。
- `SavedData#save(CompoundTag, HolderLookup.Provider)`、`SavedData.Factory<>(Supplier, BiFunction<CompoundTag, Provider, T>, DataFixTypes)`。
- `Minecraft#getDeltaFrameTime()` → `Minecraft#getTimer().getGameTimeDeltaTicks()`。
- `Shapes.union(a, b)` 在本版环境里叫 `Shapes.or(a, b)`。
- `Block#getDrops` 用 `LootParams.Builder`。
- 网络：`FabricPacket` / `PacketType` 已从 Fabric API 移除，改用
  `CustomPacketPayload` + `StreamCodec` + `PayloadTypeRegistry`（见 `net/NcmNetwork.java`）。

## 4. MTR 4.1 删掉、我们改用了别的入口的三处

| 原来 | 现在 |
| --- | --- |
| `org.mtr.mod.InitClient.findClosePlatform(...)` | `org.mtr.MTRClient.findClosePlatform(BlockPos, int, Consumer<Platform>)` |
| `org.mtr.mod.packet.PacketOpenPIDSConfigScreen` | `org.mtr.packet.PacketOpenBlockEntityScreen.sendDirectlyToServer(ServerLevel, ServerPlayer, BlockPos)` |
| `org.mtr.mapping.mapper.DirectionHelper.FACING` | `HorizontalDirectionalBlock.FACING` |

## 5. 构建时的坑

MTR 的 jar 是 **Loom 1.16.3** 构建的，工程用的是 **Loom 1.8.13**，Loom 会直接报
`Mod was built with a newer version of Loom (1.16.3)` 并拒绝 remap。
解决办法：把 `libs/mtr-fabric-1.21.1.jar` 的 `META-INF/MANIFEST.MF` 里
`Fabric-Loom-Version:` 的值改成 `1.8.13`（只动这一行元数据，类文件一个字节不动）。
换 MTR jar 之后要重新做一次。

## 6. 风险

MTR 4.1.0 仍是 beta，签名还可能再动。升级 MTR 时优先跑一遍
`./gradlew compileJava --offline`，按报错对照本文档逐项修即可。

## 7. 1.21.1 首次试玩反馈的三个 bug（20261130 已修）

1. **站名墙字体大小 / 颜色退出 UI 后不生效**
   4.0 时代 MTR 的 `BlockEntityExtension` 自带 NBT 同步；4.1 的站名墙方块实体基类改回
   **原版 BlockEntity**，默认 `getUpdateTag` 返回空 NBT，而客户端链路是
   `tag.isEmpty() → 直接跳过`——服务端存好的设定永远到不了客户端。
   修复：`TileEntityNcmStationName` 覆盖 `getUpdateTag`（`saveWithoutMetadata`）与
   `getUpdatePacket`（`ClientboundBlockEntityDataPacket.create`），客户端经
   `loadWithComponents → loadAdditional` 落回设定。

2. **PIDS 字体不对（全是默认像素字体）**
   `latest.log`：`Failed to load builder (nanchangmetro:pids …) java.io.IOException:
   Font is not in TTF format, was CFF`。1.21.1 的字体加载器只认 TrueType（glyf）轮廓，
   而打包的 `psd_sign.ttf` 是 CFF/OTF 内核（旧版本加载器宽容所以没事）。
   修复：用 fontTools + cu2qu 把 CFF 转成二次曲线 TrueType（65,535 字形全部转换，
   16.5 MB → 19.8 MB，冒烟测试 54 个常用字全有轮廓）。
   顺带：`font/OFL.txt` 改名 `ofl.txt`（1.21 资源路径不允许大写）。

3. **屏蔽门开门后中间多一扇静止的门**
   MTR 4.1 把 `BlockPSDAPGDoorBase#getRenderShape` 从 4.0 的 INVISIBLE 改成了 **MODEL**
   （字节码 `method_9604` → `field_11458` = MODEL 已核对）——区块层把我们的门模型
   画了一遍，BER 又按门开度画滑动门扇。修复：`BlockNanchangPSDDoor` 覆盖
   `getRenderShape` 回 `INVISIBLE`，门体全部交给 `RenderNanchangPSDDoor`。

4. **PIDS 字太大（字体修好后暴露的第二个字体问题）**
   1.20.4 的 TTF 加载器走 stb_truetype：`ScaleForPixelHeight(size)`，即
   **(ascent − descent) 占 size 像素**；1.21.1 换成 FreeType，走
   `FT_Set_Pixel_Sizes(size * oversample)`，即 **em 方框占 size 像素**。
   本字体 hhea 是 1160 / −288（unitsPerEm 1000），比值 1448/1000 = **1.448**，
   所以同样 `size: 13.0` 在新加载器下大了 45%（右侧信息栏 81px，7 个汉字 91px → 溢出）。
   修复：`font/pids.json` 的 `size` 由 13.0 改成 **9.0**（13 × 1000/1448 = 8.98）；
   换算后行高 9 × 1.448 = 13.03 px，与原版 13px 行盒一致，排版常量不用动。
