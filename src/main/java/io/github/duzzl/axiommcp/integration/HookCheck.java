package io.github.duzzl.axiommcp.integration;

import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

/**
 * Remembers which Axiom methods really got our capture hook. The hooks are optional, so an Axiom version with other
 * internals still starts; the tools that need a hook check it here and refuse instead of editing without it.
 */
public final class HookCheck implements IMixinConfigPlugin {
	private static final String HANDLER_SUFFIX = "axiommcp$capturePush";
	private static final Set<String> HOOKED = ConcurrentHashMap.newKeySet();

	/** Refuses when {@code method} of an Axiom class lacks our hook. Naming the class has loaded it already. */
	static void require(Class<?> target, String method) {
		if (!HOOKED.contains(target.getName() + "#" + method)) {
			throw unsupported(null);
		}
	}

	static IllegalStateException unsupported(Throwable cause) {
		return new IllegalStateException("This tool does not work with the installed Axiom version (its internals changed). "
				+ "Nothing was edited. Update Axiom MCP or install the Axiom version named in its README.", cause);
	}

	@Override
	public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
		for (MethodNode method : targetClass.methods) {
			for (AbstractInsnNode instruction : method.instructions) {
				if (instruction instanceof MethodInsnNode call && call.name.endsWith(HANDLER_SUFFIX)) {
					HOOKED.add(targetClassName.replace('/', '.') + "#" + method.name);
				}
			}
		}
	}

	@Override
	public void onLoad(String mixinPackage) {
	}

	@Override
	public String getRefMapperConfig() {
		return null;
	}

	@Override
	public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
		return true;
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
}
