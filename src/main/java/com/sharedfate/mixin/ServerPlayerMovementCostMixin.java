package com.sharedfate.mixin;

import com.sharedfate.perk.PerkFoodRules;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Mixin(ServerPlayer.class)
public abstract class ServerPlayerMovementCostMixin {
	@ModifyArg(method = {"checkMovementStatistics", "jumpFromGround"},
			at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerPlayer;causeFoodExhaustion(F)V"),
			index = 0, require = 8)
	private float sharedfate$movementCost(float cost) {
		return PerkFoodRules.movementCost((ServerPlayer) (Object) this, cost);
	}
}
