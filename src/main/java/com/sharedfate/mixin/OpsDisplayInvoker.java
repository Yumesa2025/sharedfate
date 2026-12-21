package com.sharedfate.mixin;

import net.minecraft.world.entity.Display;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(Display.class)
public interface OpsDisplayInvoker {
	@Invoker void invokeSetBillboardConstraints(Display.BillboardConstraints mode);
	@Invoker void invokeSetPosRotInterpolationDuration(int ticks);
}
