package com.sharedfate.client.mixin;

import com.sharedfate.net.ClientModGate;
import com.sharedfate.sync.DragonLastStandObjects;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.decoration.ArmorStand;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** 서버의 Shard도 클라이언트에는 평범한 거치대로 생겨 조준 상자를 따로 맞춰야 한다. */
@Mixin(ArmorStand.class)
abstract class DragonShardArmorStandMixin {
	@Unique private boolean sharedfate$dragonShard;

	@Inject(method = "recreateFromPacket(Lnet/minecraft/network/protocol/game/ClientboundAddEntityPacket;)V",
			at = @At("TAIL"))
	private void sharedfate$readShard(ClientboundAddEntityPacket packet, CallbackInfo ci) {
		if (!ClientModGate.active()) return;
		if (packet.getData() == DragonLastStandObjects.SHARD_SPAWN_DATA) {
			sharedfate$dragonShard = true;
			((ArmorStand) (Object) this).refreshDimensions();
		}
	}

	// 뒤늦게 도착하는 거치대 상태가 상자를 다시 계산해도 수정 크기를 유지한다.
	@Inject(method = "getDefaultDimensions(Lnet/minecraft/world/entity/Pose;)Lnet/minecraft/world/entity/EntityDimensions;",
			at = @At("HEAD"), cancellable = true)
	private void sharedfate$shardDimensions(Pose pose, CallbackInfoReturnable<EntityDimensions> cir) {
		if (!ClientModGate.active()) return;
		if (sharedfate$dragonShard) {
			cir.setReturnValue(DragonLastStandObjects.shardDimensions());
		}
	}
}
