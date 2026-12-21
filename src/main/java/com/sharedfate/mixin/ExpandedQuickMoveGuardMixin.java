package com.sharedfate.mixin;

import com.sharedfate.net.ClientModGate;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.sharedfate.inventory.ExpandedQuickMoveGuard;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** doClick의 첫 호출과 반복 호출 모두 잠긴 추가 칸에서 출발하지 못하게 한다. */
@Mixin(AbstractContainerMenu.class)
public abstract class ExpandedQuickMoveGuardMixin {
	@WrapOperation(
			method = "doClick",
			at = @At(
					value = "INVOKE",
					target = "Lnet/minecraft/world/inventory/AbstractContainerMenu;"
							+ "quickMoveStack(Lnet/minecraft/world/entity/player/Player;I)"
							+ "Lnet/minecraft/world/item/ItemStack;"))
	private ItemStack sharedfate$quickMoveGuard(
			AbstractContainerMenu menu, Player player, int index, Operation<ItemStack> original) {
		if (!ClientModGate.enabledFor(player)) return original.call(menu, player, index);
		return ExpandedQuickMoveGuard.quickMove(
				menu, player, index, (owner, slot) -> original.call(menu, owner, slot));
	}
}
