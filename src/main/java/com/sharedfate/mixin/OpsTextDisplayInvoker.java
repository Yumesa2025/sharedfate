package com.sharedfate.mixin;

import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Display;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(Display.TextDisplay.class)
public interface OpsTextDisplayInvoker {
	@Invoker void invokeSetFlags(byte flags);
	@Invoker void invokeSetText(Component text);
	@Invoker void invokeSetBackgroundColor(int color);
}
