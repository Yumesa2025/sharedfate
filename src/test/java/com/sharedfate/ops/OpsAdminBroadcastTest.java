package com.sharedfate.ops;

import net.minecraft.commands.CommandSource;
import net.minecraft.network.chat.Component;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class OpsAdminBroadcastTest {
	private static class Recipient implements CommandSource {
		@Override public void sendSystemMessage(Component message) {}
		@Override public boolean acceptsSuccess() { return true; }
		@Override public boolean acceptsFailure() { return true; }
		@Override public boolean shouldInformAdmins() { return true; }
	}

	@Test
	void opsModeHidesOnlyOtherOperators() {
		checkRecipients(true);
	}

	@Test
	void normalModeKeepsAllRecipients() {
		checkRecipients(false);
	}

	private static void checkRecipients(boolean enabled) {
		var server = new Recipient();
		var sender = new Recipient();
		var otherOp = new Recipient();
		boolean previous = OpsMode.enabled;
		try {
			OpsMode.enabled = enabled;
			assertFalse(OpsMode.shouldHideAdminBroadcast(sender, sender, server));
			assertFalse(OpsMode.shouldHideAdminBroadcast(server, sender, server));
			assertEquals(enabled, OpsMode.shouldHideAdminBroadcast(otherOp, sender, server));
			assertFalse(OpsMode.shouldHideAdminBroadcast(server, server, server));
			assertEquals(enabled, OpsMode.shouldHideAdminBroadcast(otherOp, server, server));
		} finally {
			OpsMode.enabled = previous;
		}
	}
}
