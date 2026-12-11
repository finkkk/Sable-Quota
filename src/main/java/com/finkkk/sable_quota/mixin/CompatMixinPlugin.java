package com.finkkk.sable_quota.mixin;

import net.neoforged.fml.loading.FMLLoader;
import net.neoforged.fml.loading.LoadingModList;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.util.List;
import java.util.Set;

/**
 * 可选兼容 Mixin 插件：按目标模组/目标类是否实际存在决定是否加载对应兼容 Mixin，
 * 确保任意第三方可选模组（Simulated、Create、Let It Walk、Sable Photomancy、
 * Simulated Coasters、Create Aeronautics Toolgun）未安装时 0 报错、0 日志警告、100% 静默跳过。
 */
public final class CompatMixinPlugin implements IMixinConfigPlugin {

    @Override
    public void onLoad(String mixinPackage) {
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        String simpleName = simpleNameOf(mixinClassName);
        if (simpleName.startsWith("Simulated")) {
            return isPresent("simulated", targetClassName);
        }
        if (simpleName.startsWith("Create")) {
            return isPresent("create", targetClassName);
        }
        if (simpleName.startsWith("LetItWalk")) {
            return isPresent("let_it_walk", targetClassName);
        }
        if (simpleName.startsWith("Photomancy")) {
            return isPresent("sable_schematic_api", targetClassName);
        }
        if (simpleName.startsWith("Coasters")) {
            return isPresent("simulatedcoasters", targetClassName);
        }
        if (simpleName.startsWith("Toolgun")) {
            return isPresent("aeronauticsstructuretool", targetClassName);
        }
        return hasClassResource(targetClassName);
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {
    }

    @Override
    public List<String> getMixins() {
        return null;
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
    }

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
    }

    private static boolean isPresent(String modId, String targetClassName) {
        LoadingModList modList = FMLLoader.getLoadingModList();
        if (modList != null && modList.getModFileById(modId) != null) {
            return true;
        }
        return hasClassResource(targetClassName);
    }

    private static boolean hasClassResource(String targetClassName) {
        if (targetClassName == null || targetClassName.isEmpty()) {
            return false;
        }
        ClassLoader loader = CompatMixinPlugin.class.getClassLoader();
        if (loader == null) {
            return false;
        }
        String resourcePath = targetClassName.replace('.', '/') + ".class";
        return loader.getResource(resourcePath) != null;
    }

    private static String simpleNameOf(String fullClassName) {
        int lastDot = fullClassName.lastIndexOf('.');
        return lastDot >= 0 ? fullClassName.substring(lastDot + 1) : fullClassName;
    }
}
