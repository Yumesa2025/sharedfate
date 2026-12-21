package com.sharedfate.mixin;

import com.sharedfate.ops.OpsNameTags;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ServerPlayer.class)
public abstract class OpsServerPlayerNameMixin {
	@Inject(method = "getTabListDisplayName", at = @At("HEAD"), cancellable = true)
	private void sharedfate$tabName(CallbackInfoReturnable<Component> info) {
		if ((Object) this instanceof ServerPlayer player) {
			Component name = OpsNameTags.display(player);
			if (name != null) info.setReturnValue(name);
		}
	}
}
