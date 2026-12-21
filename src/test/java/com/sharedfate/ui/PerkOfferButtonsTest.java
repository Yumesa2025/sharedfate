package com.sharedfate.ui;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PerkOfferButtonsTest {
	@Test
	void keepsRerollCenteredWhenRoomy() {
		var row = PerkOfferButtons.fit(400, 8, true);
		assertEquals(130, row.rerollX());
		assertEquals(48, row.ownedX());
		assertEquals(16, row.ownedHeight());
		assertEquals(0, row.columnWidth());
	}

	@Test
	void centersPairWhenNarrow() {
		var row = PerkOfferButtons.fit(250, 8, true);
		assertEquals(14, row.ownedX());
		assertEquals(96, row.rerollX());
	}

	@Test
	void hidesOwnedBelowMinimumWidth() {
		var row = PerkOfferButtons.fit(237, 8, true);
		assertFalse(row.showOwned());
		assertEquals(48, row.rerollX());
		assertEquals(0, row.columnWidth());
	}

	@Test
	void keepsLeftColumnWithoutReroll() {
		var row = PerkOfferButtons.fit(400, 8, false);
		assertEquals(8, row.ownedX());
		assertEquals(78, row.columnWidth());
		assertEquals(14, row.ownedHeight());
		assertEquals(240, row.modalHeight(240, 180));
	}

	@Test
	void keepsButtonsApartAndInsideMargins() {
		for (int width = 238; width <= 600; width++) {
			var row = PerkOfferButtons.fit(width, 8, true);
			assertTrue(row.showOwned());
			assertTrue(row.ownedX() >= 8);
			assertEquals(row.ownedX() + 78 + 4, row.rerollX());
			assertTrue(row.rerollX() + row.rerollWidth() <= width - 8);
		}
	}

	@Test
	void leavesCloseButtonBelowModalFrame() {
		var row = PerkOfferButtons.fit(400, 8, true);
		var panel = OwnedPerkPanelLayout.fit(400, row.modalHeight(240, 180), 10, 9, 6);
		assertTrue(panel.visible());
		assertTrue(panel.bottom() + 2 < 180);
		assertFalse(OwnedPerkPanelLayout.fit(400, row.modalHeight(240, 40), 10, 9, 6).visible());
	}
}
