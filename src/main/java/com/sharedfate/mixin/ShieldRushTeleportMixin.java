package com.sharedfate.mixin;

import com.sharedfate.perk.PerkShieldCombat;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerGamePacketListenerImpl.class)
abstract class ShieldRushTeleportMixin {
	@Shadow public ServerPlayer player;

	@Inject(method = "teleport(Lnet/minecraft/world/entity/PositionMoveRotation;Ljava/util/Set;)V", at = @At("HEAD"))
	private void sharedfate$stopRush(CallbackInfo ci) {
		PerkShieldCombat.onTeleport(player.getUUID());
	}
}
