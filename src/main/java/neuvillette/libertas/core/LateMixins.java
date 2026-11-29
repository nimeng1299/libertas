package neuvillette.libertas.core;

import java.util.Collections;
import java.util.List;
import java.util.Set;

import com.gtnewhorizon.gtnhmixins.ILateMixinLoader;
import com.gtnewhorizon.gtnhmixins.LateMixin;

/// Witchery 是普通 mod(非 coremod), 它的 jar 要等 FML 完成 mod 发现之后才被加进 classpath。
///
/// 如果把 `TileEntityAltarMixin` 写在 `mixins.libertas.json` 这类初始阶段配置里, Mixin 会在
/// classpath 还不完整的时候就去解析目标类 `BlockAltar$TileEntityAltar`, 解析失败后
/// `LaunchClassLoader.getClassBytes()` 会把类名写进 `negativeResourceCache` —— 这是一份**永久**
/// 的负缓存。等 Witchery 真正 preInit、`WitcheryBlocks` 需要加载这个内部类时, 负缓存直接返回
/// null 字节码, `findClass` 在 `defineClass` 处 NPE, 最终抛成 NoClassDefFoundError 导致启动失败。
///
/// 所以目标为「其他 mod」的 mixin 必须走 GTNHMixins 的 late 通道: 实现 {@link ILateMixinLoader}
/// 并加 {@link LateMixin} 注解(1.7.10 的 ASMDataTable 限制要求两者同时存在), GTNHMixins 会在
/// mod 全部加载完成、classpath 完整之后再把这个配置入队给 Mixin。
@LateMixin
public class LateMixins implements ILateMixinLoader {

    @Override
    public String getMixinConfig() {
        return "mixins.libertas.late.json";
    }

    @Override
    public List<String> getMixins(Set<String> loadedMods) {
        // 没装 Witchery 就不入队, 免得无谓地去解析目标类
        if (!loadedMods.contains("witchery")) return Collections.emptyList();
        return Collections.singletonList("TileEntityAltarMixin");
    }
}
