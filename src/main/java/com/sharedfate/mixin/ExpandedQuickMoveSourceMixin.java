package com.sharedfate.mixin;

import com.sharedfate.inventory.ExpandedMenuLayout;
import com.sharedfate.inventory.ExpandedQuickMoveFallback;
import net.minecraft.world.inventory.*;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * 26.4에서 아래 메뉴는 먼저 slots.get(index)로 출발 Slot을 저장한 뒤 번호로 목적지를 고른다.
 * 실제 칸을 읽은 다음에만 번호를 위 세 줄의 첫 번호로 바꾼다. 슬롯 목록이나 내용은 그대로 두고
 * 재료 판정·우선순위·수량 제한은 바닐라가, 출발 칸 정리는 실제 Slot이 맡는다.
 * 상자류·제작기·인챈트대는 창 밖 번호를 모두 같은 방식으로 처리하므로 바꿀 필요가 없다.
 */
@Mixin({ItemCombinerMenu.class, GrindstoneMenu.class, LoomMenu.class, CartographyTableMenu.class,
		StonecutterMenu.class, CraftingMenu.class, AbstractFurnaceMenu.class, BrewingStandMenu.class,
		BeaconMenu.class, MerchantMenu.class, AbstractMountInventoryMenu.class})
public abstract class ExpandedQuickMoveSourceMixin {
	@ModifyVariable(method = "quickMoveStack", argsOnly = true, index = 2,
			at = @At(value = "INVOKE", ordinal = 0,
					target = "Lnet/minecraft/world/inventory/Slot;hasItem()Z"))
	private int sharedfate$classifyExtraAsMain(int index) {
		AbstractContainerMenu menu = (AbstractContainerMenu) (Object) this;
		return ExpandedQuickMoveFallback.fromExtraSlot(menu, index)
				? ((ExpandedMenuLayout) menu).sharedfate$playerSlotStart() : index;
	}
}
