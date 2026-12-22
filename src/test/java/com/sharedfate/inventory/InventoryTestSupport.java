package com.sharedfate.inventory;

import com.sharedfate.TestBootstrap;
import com.sharedfate.team.TeamAwareEquipment;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.dedicated.DedicatedServer;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.player.*;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.SavedDataStorage;
import java.nio.file.Path;
import java.util.UUID;

final class InventoryTestSupport {
	static <T> T shell(Class<T> type) throws Exception {
		var field = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
		field.setAccessible(true);
		return type.cast(((sun.misc.Unsafe) field.get(null)).allocateInstance(type));
	}

	static void set(Class<?> owner, Object target, String name, Object value) throws Exception {
		var field = owner.getDeclaredField(name);
		field.setAccessible(true);
		field.set(target, value);
	}

	static void prepare(Player p, Level level) throws Exception {
		set(Entity.class, p, "level", level);
		set(Entity.class, p, "position", net.minecraft.world.phys.Vec3.ZERO);
		set(Entity.class, p, "random", net.minecraft.util.RandomSource.create());
		set(Level.class, level, "random", net.minecraft.util.RandomSource.create());
		set(Entity.class, p, "uuid", UUID.randomUUID());
		set(Player.class, p, "abilities", new Abilities());
		var equipment = new TeamAwareEquipment(p);
		set(LivingEntity.class, p, "equipment", equipment);
		set(Player.class, p, "inventory", new Inventory(p, equipment));
	}

	static DedicatedServer server(Path dir) throws Exception {
		var server = shell(DedicatedServer.class);
		set(MinecraftServer.class, server, "savedDataStorage",
				new SavedDataStorage(dir, null, TestBootstrap.registries()));
		var managers = shell(net.minecraft.server.ReloadableServerResources.class);
		set(managers.getClass(), managers, "fullRegistryHolder",
				new net.minecraft.server.ReloadableServerRegistries.Holder(TestBootstrap.registries()));
		var resources = MinecraftServer.class.getDeclaredField("resources").getType().getDeclaredConstructors()[0];
		resources.setAccessible(true);
		set(MinecraftServer.class, server, "resources", resources.newInstance(null, managers));
		return server;
	}
}
