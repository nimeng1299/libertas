package neuvillette.libertas.machines;

import static com.gtnewhorizon.structurelib.structure.StructureUtility.ofBlock;
import static gregtech.api.util.GTStructureUtility.buildHatchAdder;
import static net.minecraft.util.StatCollector.translateToLocal;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;

import javax.annotation.Nonnull;

import net.minecraft.block.Block;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.IChatComponent;
import net.minecraft.world.World;
import net.minecraftforge.common.util.ForgeDirection;
import net.minecraftforge.oredict.OreDictionary;

import com.gtnewhorizon.structurelib.StructureLibAPI;
import com.gtnewhorizon.structurelib.alignment.IAlignmentLimits;
import com.gtnewhorizon.structurelib.alignment.constructable.ISurvivalConstructable;
import com.gtnewhorizon.structurelib.structure.IItemSource;
import com.gtnewhorizon.structurelib.structure.IStructureDefinition;
import com.gtnewhorizon.structurelib.structure.IStructureElement;
import com.gtnewhorizon.structurelib.structure.ISurvivalBuildEnvironment;
import com.gtnewhorizon.structurelib.structure.StructureDefinition;
import com.gtnewhorizon.structurelib.structure.StructureUtility;

import gregtech.api.GregTechAPI;
import gregtech.api.casing.Casings;
import gregtech.api.enums.HatchElement;
import gregtech.api.enums.Textures;
import gregtech.api.interfaces.IHatchElement;
import gregtech.api.interfaces.IIconContainer;
import gregtech.api.interfaces.ITexture;
import gregtech.api.interfaces.metatileentity.IMetaTileEntity;
import gregtech.api.interfaces.tileentity.IGregTechTileEntity;
import gregtech.api.metatileentity.implementations.MTEHatchInputBus;
import gregtech.api.recipe.check.CheckRecipeResult;
import gregtech.api.recipe.check.CheckRecipeResultRegistry;
import gregtech.api.render.TextureFactory;
import gregtech.api.structure.error.StructureError;
import gregtech.api.util.IGTHatchAdder;
import gregtech.api.util.MultiblockTooltipBuilder;
import neuvillette.libertas.blocks.ModBlocks;
import neuvillette.libertas.blocks.TileAzureTear;
import thaumcraft.api.ThaumcraftApi;
import thaumcraft.api.ThaumcraftApiHelper;
import thaumcraft.api.aspects.Aspect;
import thaumcraft.api.aspects.AspectList;
import thaumcraft.api.crafting.InfusionRecipe;
import thaumcraft.common.config.ConfigBlocks;
import thaumcraft.common.tiles.TileInfusionMatrix;
import thaumcraft.common.tiles.TileInfusionPillar;
import thaumcraft.common.tiles.TilePedestal;

/**
 * 秘纹织契：围绕神秘时代注魔祭坛（符文矩阵 + 台座 + 注魔支柱 + 碧空之泪）搭建的多方块，
 * 自动执行神秘注魔配方（{@link InfusionRecipe}）。中心物品与组件都从输入总线取料，
 * 要素从要素熔炼仓抽取，产物进输出总线；并行 1（每轮只做一次注魔），固定 5 秒（100 tick）耗时。
 *
 * <p>
 * 特殊方块（矩阵/台座/支柱/碧空之泪）的校验要求对应 TileEntity 存在，但元素本身是可以代放的：
 * 创造建造与 NEI 预览会直接把方块放出来，生存建造则照常从材料来源扣除物品。
 */
public class MTERunewovenPact extends MTELibertasMultiBlockBase<MTERunewovenPact> implements ISurvivalConstructable {

    private static final String STRUCTURE_PIECE_MAIN = "main";

    /** 固定耗时：5 秒。 */
    public static final int DURATION_TICKS = 100;

    /**
     * 来自 mte/RunewovenPact.txt 的 Normal Scan 原样数据：外层数组是深度 C（前→后），内层字符串是高度 B
     * （下→上），字符是宽度 A（左→右），与 {@link StructureDefinition.Builder#addShape} 直接消费的顺序一致，
     * 无需 transpose。'~' 为控制器占位；C/D/E/F 为不能代放的特殊方块（碧空之泪/符文矩阵/台座/注魔支柱），
     * B 为注魔支柱柱身（blockStoneDevice meta 6），空格为通配。
     */
    // spotless:off
    private static final String[][] SHAPE = new String[][] {
        { "       ", "       ", "       ", "  EEE  ", "AAA~AAA" },
        { "       ", "       ", "       ", "       ", "AAAAAAA" },
        { "       ", "       ", "  B B  ", "E F F E", "AAAAAAA" },
        { "       ", "   D   ", "       ", "E  E  E", "AAACAAA" },
        { "       ", "       ", "  B B  ", "E F F E", "AAAAAAA" },
        { "       ", "       ", "       ", "       ", "AAAAAAA" },
        { "       ", "       ", "       ", "  EEE  ", "AAAAAAA" } };
    // spotless:on

    // Offsets: 3, 4, 0 —— 控制器在结构中的 (水平, 垂直, 深度) 偏移，即顶层前侧正中
    private static final int OFFSET_HORIZONTAL = 3, OFFSET_VERTICAL = 4, OFFSET_DEPTH = 0;

    private static final IStructureDefinition<MTERunewovenPact> STRUCTURE_DEFINITION = StructureDefinition
        .<MTERunewovenPact>builder()
        .addShape(STRUCTURE_PIECE_MAIN, SHAPE)
        .addElement(
            'A',
            buildHatchAdder(MTERunewovenPact.class)
                .atLeast(HatchElement.InputBus, HatchElement.OutputBus, new EssentiaMelterHatchElement())
                .casingIndex(Casings.FrostProofMachineCasing.getTextureId())
                .hint(1)
                .buildAndChain(ofBlock(GregTechAPI.sBlockCasings2, 1)))
        .addElement('B', ofBlock(ConfigBlocks.blockStoneDevice, 6))
        .addElement('C', placeableTile(TileAzureTear.class, ModBlocks.azureTear, 0))
        .addElement('D', placeableTile(TileInfusionMatrix.class, ConfigBlocks.blockStoneDevice, 2))
        .addElement('E', placeableTile(TilePedestal.class, ConfigBlocks.blockStoneDevice, 1))
        .addElement('F', placeableTile(TileInfusionPillar.class, ConfigBlocks.blockStoneDevice, 3))
        .build();

    // blockbench/runewovenPactController.bbmodel 设计，对应 assets/libertas/textures/blocks/machines/ 下贴图
    private static final IIconContainer FRONT_ICON = Textures.BlockIcons.custom("libertas", "machines/runewoven_pact");
    private static final ITexture FRONT_TEXTURE = TextureFactory.builder()
        .addIcon(FRONT_ICON)
        .extFacing()
        .build();

    /** 挂接在结构里的要素熔炼仓，注魔配方所需的要素从这里抽取。 */
    public final List<MTEHatchEssentiaMelter> mEssentiaMelters = new ArrayList<>();

    public MTERunewovenPact(String aName) {
        super(aName);
    }

    public MTERunewovenPact(int aID, String aName, String aRegionalName) {
        super(aID, aName, aRegionalName);
    }

    @Override
    protected MultiblockTooltipBuilder createTooltip() {
        return new MultiblockTooltipBuilder().addMachineType(translateToLocal("libertas.mbtt.runewoven_pact.type"))
            .addInfo(translateToLocal("libertas.mbtt.runewoven_pact.info.1"))
            .addInfo(translateToLocal("libertas.mbtt.runewoven_pact.info.2"))
            .addInfo(translateToLocal("libertas.mbtt.shared.info.essentia"))
            .addInfo(translateToLocal("libertas.mbtt.runewoven_pact.info.3"))
            .addInfo(translateToLocal("libertas.mbtt.shared.info.missing"))
            .beginStructureBlock(7, 5, 7, true)
            .addController(translateToLocal("libertas.mbtt.runewoven_pact.controller"))
            .addCasing("0-47", translateToLocal("libertas.mbtt.runewoven_pact.casing"), false)
            .addOtherStructurePart(
                translateToLocal("libertas.mbtt.part.input_bus"),
                translateToLocal("libertas.mbtt.runewoven_pact.input_bus.desc"),
                1)
            .addOtherStructurePart(
                translateToLocal("libertas.mbtt.part.output_bus"),
                translateToLocal("libertas.mbtt.part.output_bus.desc"),
                1)
            .addOtherStructurePart(
                translateToLocal("libertas.mbtt.part.essentia_melter"),
                translateToLocal("libertas.mbtt.part.essentia_melter.desc"),
                1)
            .addStructureInfo(translateToLocal("libertas.mbtt.runewoven_pact.structure.1"))
            .addStructureInfo(translateToLocal("libertas.mbtt.runewoven_pact.structure.2"))
            .addStructureInfo(translateToLocal("libertas.mbtt.runewoven_pact.structure.3"))
            .addStructureFooter(translateToLocal("libertas.mbtt.footer.1"))
            .addStructureFooter(translateToLocal("libertas.mbtt.footer.2"))
            .toolTipFinisher("Libertas");
    }

    @Override
    public IStructureDefinition<MTERunewovenPact> getStructureDefinition() {
        return STRUCTURE_DEFINITION;
    }

    @Override
    public void construct(ItemStack stackSize, boolean hintsOnly) {
        buildPiece(STRUCTURE_PIECE_MAIN, stackSize, hintsOnly, OFFSET_HORIZONTAL, OFFSET_VERTICAL, OFFSET_DEPTH);
    }

    @Override
    public int survivalConstruct(ItemStack stackSize, int elementBudget, ISurvivalBuildEnvironment env) {
        if (mMachine) return -1;
        // NEI 预览（BlockRenderer6343）没有物品来源，台座/矩阵/支柱/碧空之泪这些"只能手放"的元素还会让生存遍历中断，
        // 这里直接退回创造式搭建，保证预览能把整个结构画出来（游戏内建造与结构检查不受影响）
        if (isInStructurePreview()) return previewConstruct(stackSize);
        return survivalBuildPiece(
            STRUCTURE_PIECE_MAIN,
            stackSize,
            OFFSET_HORIZONTAL,
            OFFSET_VERTICAL,
            OFFSET_DEPTH,
            elementBudget,
            env,
            false,
            true);
    }

    @Override
    public void checkMachine(IGregTechTileEntity aBaseMetaTileEntity, ItemStack aStack, List<StructureError> errors) {
        checkPiece(STRUCTURE_PIECE_MAIN, OFFSET_HORIZONTAL, OFFSET_VERTICAL, OFFSET_DEPTH, errors);
    }

    @Override
    public void clearHatches() {
        super.clearHatches();
        mEssentiaMelters.clear();
    }

    @Override
    public boolean getDefaultHasMaintenanceChecks() {
        return false;
    }

    @Override
    public IAlignmentLimits getAlignmentLimits() {
        return IAlignmentLimits.UPRIGHT;
    }

    @Override
    public IMetaTileEntity newMetaEntity(IGregTechTileEntity aTileEntity) {
        return new MTERunewovenPact(mName);
    }

    @Override
    public ITexture[] getTexture(IGregTechTileEntity aBaseMetaTileEntity, ForgeDirection side, ForgeDirection aFacing,
        int colorIndex, boolean aActive, boolean redstoneLevel) {
        if (side == aFacing) {
            return new ITexture[] { FRONT_TEXTURE };
        }
        return new ITexture[] { Casings.FrostProofMachineCasing.getCasingTexture() };
    }

    // -----------------------------------------------------------------------
    // 结构部件：输入/输出总线走标准元素，要素熔炼仓走自定义元素
    // -----------------------------------------------------------------------

    /**
     * 可以真的被放下的"特殊方块"元素：校验时要求该位置是指定 TileEntity（与原 {@code ofSpecificTileAdder} 一致），
     * 但建造时会把方块放出来。
     *
     * <p>
     * 原来的 {@code ofSpecificTileAdder} 属于 {@code IStructureElementNoPlacement}：{@code placeBlock} 恒为
     * {@code false}、生存建造的 {@code survivalPlaceBlock} 恒返回 {@code REJECT}。结果就是创造建造和 NEI 预览都
     * 放不出符文矩阵/台座/注魔支柱/碧空之泪（预览里还会因为这个 {@code REJECT} 中断整轮遍历）。
     */
    private static <E extends TileEntity> IStructureElement<MTERunewovenPact> placeableTile(Class<E> tileClass,
        Block block, int meta) {
        return new IStructureElement<MTERunewovenPact>() {

            @Override
            public boolean check(MTERunewovenPact t, World world, int x, int y, int z) {
                return tileClass.isInstance(world.getTileEntity(x, y, z));
            }

            @Override
            public boolean placeBlock(MTERunewovenPact t, World world, int x, int y, int z, ItemStack trigger) {
                world.setBlock(x, y, z, block, meta, 2);
                return true;
            }

            @Override
            public boolean spawnHint(MTERunewovenPact t, World world, int x, int y, int z, ItemStack trigger) {
                StructureLibAPI.hintParticle(world, x, y, z, block, meta);
                return true;
            }

            @Override
            public PlaceResult survivalPlaceBlock(MTERunewovenPact t, World world, int x, int y, int z,
                ItemStack trigger, IItemSource s, EntityPlayerMP actor, Consumer<IChatComponent> chatter) {
                return StructureUtility.survivalPlaceBlock(block, meta, world, x, y, z, s, actor, chatter);
            }
        };
    }

    private boolean addEssentiaMelterToMachineList(IGregTechTileEntity tileEntity, Short baseCasingIndex) {
        if (tileEntity == null) return false;
        IMetaTileEntity metaTileEntity = tileEntity.getMetaTileEntity();
        if (metaTileEntity instanceof MTEHatchEssentiaMelter melter && !mEssentiaMelters.contains(melter)) {
            melter.updateTexture(baseCasingIndex);
            addIfSmartInput(melter);
            return mEssentiaMelters.add(melter);
        }
        return false;
    }

    private static class EssentiaMelterHatchElement implements IHatchElement<MTERunewovenPact> {

        @Override
        public List<? extends Class<? extends IMetaTileEntity>> mteClasses() {
            return Collections.singletonList(MTEHatchEssentiaMelter.class);
        }

        @Override
        public IGTHatchAdder<? super MTERunewovenPact> adder() {
            return MTERunewovenPact::addEssentiaMelterToMachineList;
        }

        @Override
        public String name() {
            return "Essentia Melter";
        }

        @Override
        public long count(MTERunewovenPact pact) {
            return pact.mEssentiaMelters.size();
        }
    }

    // -----------------------------------------------------------------------
    // 配方逻辑：注魔配方（Thaumcraft InfusionRecipe），中心物品与组件都从输入总线
    // 取料（TC 的台座/矩阵原料池合并为总线物品池，多余物品不阻碍匹配），要素从
    // 熔炼仓抽取，产物进输出总线；并行 1（每轮只做一次注魔），固定 100 tick。
    // 不做研究解锁与不稳定度判定（机器合成无玩家参与）。
    //
    // 取料分三步：只读判定配方 → 校验要素 → 真正扣料。
    // 之所以要先判定再扣料：早期实现是"先试探性扣料、要素不足再归还"，而归还只在
    // 配方原料齐备时才会发生。要素不足的机器会每 tick 走一遍"扣料/归还"，此时玩家只要
    // 从输入总线拿走任意一件非核心物品（组件），配方就变成"中心物品够、组件不齐"，
    // 于是试探性扣掉的中心物品直接进了失败分支被丢掉——表现就是"拿起非核心物品，
    // 核心物品被吃掉"。现在要素不足时总线一个物品都不会动，没有再归还的必要。
    // -----------------------------------------------------------------------

    @Override
    @Nonnull
    public CheckRecipeResult checkProcessing() {
        // 汇总所有熔炼仓的可用要素（可能为空：此时缺口即配方全部需求，GUI 会提示）
        AspectList available = new AspectList();
        for (MTEHatchEssentiaMelter melter : mEssentiaMelters) {
            for (Aspect aspect : melter.getStoredEssentia()
                .getAspects()) {
                available.add(aspect, melter.getAspectAmount(aspect));
            }
        }

        // 第一步：只读判定，找到第一个原料齐备的配方（不动任何真实库存）
        final InfusionRecipe recipe = findMatchingRecipe();
        if (recipe == null) return CheckRecipeResultRegistry.NO_RECIPE;

        // 第二步：要素不够就只报缺口，总线上的物品原封不动
        AspectList missing = computeDeficit(recipe.getAspects(), available);
        if (missing.size() > 0) return new ResultInsufficientEssentia(missing);

        // 第三步：要素齐备才真正扣料（中途失败则整体归还，不会凭空吞物品）
        if (!consumeRecipeItems(recipe)) return CheckRecipeResultRegistry.NO_RECIPE;

        drainEssentia(recipe.getAspects(), available);
        for (MTEHatchInputBus bus : mInputBusses) {
            bus.getBaseMetaTileEntity()
                .markDirty();
        }
        mOutputItems = new ItemStack[] { ((ItemStack) recipe.getRecipeOutput()).copy() };
        mMaxProgresstime = DURATION_TICKS;
        mEfficiency = 10000;
        mEfficiencyIncrease = 10000;
        return CheckRecipeResultRegistry.SUCCESSFUL;
    }

    /**
     * 遍历神秘注魔配方，返回第一个原料齐备（中心物品 + 全部组件都能从输入总线凑齐）的配方。
     *
     * <p>
     * 判定完全在 {@link InputSnapshot} 这份只读快照上模拟取料，不碰真实库存：要素不足的机器
     * 每 tick 都会跑一遍本方法，这样总线既不会掉物品，也不会被反复标脏/刷新 GUI。
     */
    private InfusionRecipe findMatchingRecipe() {
        final InputSnapshot snapshot = new InputSnapshot(mInputBusses);
        for (Object recipeObject : ThaumcraftApi.getCraftingRecipes()) {
            if (!(recipeObject instanceof InfusionRecipe recipe)) continue;
            if (!(recipe.getRecipeOutput() instanceof ItemStack)) continue;
            final ItemStack central = recipe.getRecipeInput();
            final ItemStack[] components = recipe.getComponents();
            if (central == null || components == null) continue;

            // 每个配方都从"总线当前存货"重新模拟，前一个配方试探出的结果不带进下一个
            snapshot.reset();
            if (!snapshot.take(central)) continue;
            boolean complete = true;
            for (ItemStack component : components) {
                // TC 组件数组里的 null 是"任意物品"通配位
                if (!snapshot.take(component)) {
                    complete = false;
                    break;
                }
            }
            if (complete) return recipe;
        }
        return null;
    }

    /**
     * 真正从输入总线扣掉配方的中心物品与全部组件。理论上 {@link #findMatchingRecipe()} 已经保证
     * 取得到；万一中途取不到（例如期间库存被改动），已扣掉的部分通过
     * {@link #rollbackLastConsumption()} 整体归还，绝不留半截扣料。
     */
    private boolean consumeRecipeItems(InfusionRecipe recipe) {
        mLastConsumption.clear();
        boolean complete = takeOne(recipe.getRecipeInput());
        if (complete) {
            for (ItemStack component : recipe.getComponents()) {
                if (!takeOne(component)) {
                    complete = false;
                    break;
                }
            }
        }
        if (!complete) {
            rollbackLastConsumption();
            return false;
        }
        mLastConsumption.clear();
        return true;
    }

    /** 最近一次 {@link #consumeRecipeItems} 扣掉的槽位（同一槽位可能被多次取用，按次记录），用于整体回滚。 */
    private final List<ConsumedSlot> mLastConsumption = new ArrayList<>();

    /**
     * 从输入总线取一件与 expected 匹配的物品（expected 为 null 表示任意物品），取到即扣减 1
     * 并记录进 {@link #mLastConsumption}。
     */
    private boolean takeOne(ItemStack expected) {
        for (MTEHatchInputBus bus : mInputBusses) {
            for (int slot = 0; slot < bus.mInventory.length; slot++) {
                // 编程电路槽是玩家的配置位，不参与配方取料（与 InputSnapshot 保持一致的取料范围）
                if (!bus.isValidSlot(slot)) continue;
                ItemStack stack = bus.mInventory[slot];
                if (stack == null || stack.stackSize <= 0) continue;
                if (expected != null && !matchesRecipeStack(stack, expected)) continue;
                mLastConsumption.add(new ConsumedSlot(bus, slot, stack));
                if (--stack.stackSize <= 0) bus.mInventory[slot] = null;
                return true;
            }
        }
        return false;
    }

    /**
     * 把 {@link #mLastConsumption} 里扣掉的物品一件件还回去。
     *
     * <p>
     * 归还以"被扣减的那个 ItemStack 实例"为准：槽位空了就把它放回原槽位，槽位里仍是它就只把数量加回来；
     * 若原槽位已经被别的东西占住（正常流程不会发生，属于兜底），则退回栈大小并找第一个空槽存放，
     * 保证物品不会因为找不到位置而凭空消失。
     */
    private void rollbackLastConsumption() {
        for (ConsumedSlot consumed : mLastConsumption) {
            consumed.stack.stackSize++;
            ItemStack inSlot = consumed.bus.mInventory[consumed.slot];
            if (inSlot == consumed.stack) continue;
            if (inSlot == null) {
                consumed.bus.mInventory[consumed.slot] = consumed.stack;
                continue;
            }
            // 原槽位被占：另找一个空槽放回（没有空槽时该物品仍留在被扣减的实例里，不会被吞掉）
            for (int slot = 0; slot < consumed.bus.mInventory.length; slot++) {
                if (!consumed.bus.isValidSlot(slot)) continue;
                if (consumed.bus.mInventory[slot] == null) {
                    consumed.bus.mInventory[slot] = consumed.stack;
                    break;
                }
            }
        }
        mLastConsumption.clear();
    }

    private static class ConsumedSlot {

        final MTEHatchInputBus bus;
        final int slot;
        /** 被扣减的同一 ItemStack 对象（回滚时归还一件并放回槽位）。 */
        final ItemStack stack;

        ConsumedSlot(MTEHatchInputBus bus, int slot, ItemStack stack) {
            this.bus = bus;
            this.slot = slot;
            this.stack = stack;
        }
    }

    /**
     * 输入总线的只读盘点：记下每一格可消耗物品及其数量，{@link #take} 只在快照内扣减计数。
     *
     * <p>
     * 用于"找配方"这种每 tick 都要跑一遍的判定。直接对着真实库存做试探性扣料再归还，一旦某条
     * 归还路径漏了（或配方在中途变得不齐备），物品就被永久吞掉；快照判定从根上避免了这件事。
     */
    private static final class InputSnapshot {

        private final List<Entry> entries = new ArrayList<>();

        InputSnapshot(List<MTEHatchInputBus> buses) {
            for (MTEHatchInputBus bus : buses) {
                for (int slot = 0; slot < bus.mInventory.length; slot++) {
                    // 与 takeOne 保持一致的取料范围：编程电路槽等非物品槽不参与
                    if (!bus.isValidSlot(slot)) continue;
                    ItemStack stack = bus.mInventory[slot];
                    if (stack == null || stack.stackSize <= 0) continue;
                    entries.add(new Entry(stack));
                }
            }
        }

        /** 恢复到"盘点时"的存量，供下一个配方重新模拟。 */
        void reset() {
            for (Entry entry : entries) entry.remaining = entry.stack.stackSize;
        }

        /** 模拟取一件与 expected 匹配的物品（expected 为 null 表示任意物品）。 */
        boolean take(ItemStack expected) {
            for (Entry entry : entries) {
                if (entry.remaining <= 0) continue;
                if (expected != null && !matchesRecipeStack(entry.stack, expected)) continue;
                entry.remaining--;
                return true;
            }
            return false;
        }

        private static final class Entry {

            final ItemStack stack;
            int remaining;

            Entry(ItemStack stack) {
                this.stack = stack;
                this.remaining = stack.stackSize;
            }
        }
    }

    /**
     * 与 TC InfusionRecipe.areItemStacksEqual(candidate, expected, fuzzy=true) 相同的匹配语义：
     * NBT 需满足 areItemStackTagsEqualForCrafting，支持矿物词典模糊匹配与 meta 32767 通配。
     */
    private static boolean matchesRecipeStack(ItemStack candidate, ItemStack expected) {
        ItemStack c = candidate.copy();
        if (expected.getItemDamage() == OreDictionary.WILDCARD_VALUE) c.setItemDamage(OreDictionary.WILDCARD_VALUE);
        if (!ThaumcraftApiHelper.areItemStackTagsEqualForCrafting(c, expected)) return false;
        final int oreId = OreDictionary.getOreID(c);
        if (oreId != -1 && ThaumcraftApiHelper.containsMatch(
            false,
            new ItemStack[] { expected },
            OreDictionary.getOres(oreId)
                .toArray(new ItemStack[0])))
            return true;
        return c.getItem() == expected.getItem() && (c.getItemDamage() == expected.getItemDamage()
            || expected.getItemDamage() == OreDictionary.WILDCARD_VALUE);
    }

    /**
     * 计算配方要素需求与当前可用要素之间的缺口；返回空列表表示要素充足。
     */
    private static AspectList computeDeficit(AspectList required, AspectList available) {
        AspectList deficit = new AspectList();
        if (required == null) return deficit;
        for (Aspect aspect : required.getAspects()) {
            int lack = required.getAmount(aspect) - available.getAmount(aspect);
            if (lack > 0) deficit.add(aspect, lack);
        }
        return deficit;
    }

    private void drainEssentia(AspectList required, AspectList available) {
        if (required == null) return;
        for (Aspect aspect : required.getAspects()) {
            int remaining = required.getAmount(aspect);
            for (MTEHatchEssentiaMelter melter : mEssentiaMelters) {
                if (remaining <= 0) break;
                remaining -= melter.takeAspect(aspect, remaining);
            }
            available.remove(aspect, required.getAmount(aspect));
        }
    }
}
