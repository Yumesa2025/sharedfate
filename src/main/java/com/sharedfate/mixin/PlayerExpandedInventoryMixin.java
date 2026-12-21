package com.sharedfate.mixin;

import com.sharedfate.net.ClientModGate;
import com.sharedfate.inventory.ExpandedInventoryContainer;
import com.sharedfate.inventory.ExpandedInventoryManager;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ProjectileWeaponItem;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.function.Predicate;

/**
 * 26.4의 활 사용·발사와 석궁 사용·장전은 모두 Player.getProjectile을 거친다.
 * 손과 기본 가방을 다 훑은 뒤, 창작 모드나 마르지 않는 화살통의 대체 화살을
 * 만들기 전에 열린 추가 칸을 확인한다. 양쪽에서 같은 순서를 쓴다.
 */
@Mixin(Player.class)
public abstract class PlayerExpandedInventoryMixin {
	@Inject(method = "getProjectile", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/world/entity/player/Player;hasInfiniteMaterials()Z"), cancellable = true)
	private void sharedfate$findProjectileInExtra(
			ItemStack weapon, CallbackInfoReturnable<ItemStack> cir) {
		Player player = (Player) (Object) this;
		if (!ClientModGate.enabledFor(player) || !ExpandedInventoryManager.enabled()
				|| !(weapon.getItem() instanceof ProjectileWeaponItem projectileWeapon)
				|| !ExpandedInventoryManager.activeForProjectiles(player)) {
			return;
		}

		// 석궁의 일반 가방 조건은 화살만 허용한다. 손의 조건에는 폭죽도 들어 있다.
		Predicate<ItemStack> predicate = projectileWeapon.getSupportedHeldProjectiles();
		ExpandedInventoryContainer extra = ExpandedInventoryManager.extraFor(player);
		int open = ExpandedInventoryManager.unlockedFor(player);
		for (int slot = 0; slot < open; slot++) {
			ItemStack stack = extra.getItem(slot);
			if (!stack.isEmpty() && predicate.test(stack)) {
				// useAmmo가 이 원본을 split하고 메뉴가 개수 변화를 동기화한다.
				cir.setReturnValue(stack);
				return;
			}
		}
	}
}
