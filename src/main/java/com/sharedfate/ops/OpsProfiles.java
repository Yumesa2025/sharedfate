package com.sharedfate.ops;

import com.google.gson.JsonObject;
import com.sharedfate.SharedFateMod;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import java.util.*;

/** 라이브가 교체하는 파일을 읽기만 한다. 빈 결과는 바닐라 표시를 뜻한다. */
final class OpsProfiles {
	private final Path path;
	private final Set<String> warnings = new HashSet<>();
	private final Set<String> warnedPlayers = java.util.concurrent.ConcurrentHashMap.newKeySet();
	private final java.util.function.Consumer<String> log;
	private FileTime modified;
	private volatile Map<String, Profile> players;

	OpsProfiles(Path path) {
		this(path, reason -> SharedFateMod.LOGGER.warn("[OPS] 프로필 {}: {}", path, reason));
	}

	OpsProfiles(Path path, java.util.function.Consumer<String> log) {
		this.path = path;
		this.log = log;
	}

	private void warn(String reason) {
		if (warnings.add(reason)) log.accept(reason);
	}

	private void warnPlayer(String id, String reason) {
		if (warnedPlayers.add(id)) log.accept(reason + ": " + id);
	}

	void reload(boolean force) {
		try {
			FileTime time = Files.getLastModifiedTime(path);
			if (!force && time.equals(modified)) return;
			var root = Objects.requireNonNull(OpsConfig.JSON.fromJson(Files.readString(path), JsonObject.class));
			if (!"1".equals(String.valueOf(root.get("schema_version")))) {
				players = null;
				modified = time;
				warn("지원하지 않는 schema_version");
				return;
			}
			var next = new HashMap<String, Profile>();
			for (var entry : root.getAsJsonObject("players").entrySet()) {
				try {
					next.put(entry.getKey(), Profile.parse(entry.getValue().getAsJsonObject()));
				} catch (IllegalArgumentException | IllegalStateException e) {
					warnPlayer(entry.getKey(), "잘못된 항목");
				}
			}
			players = Map.copyOf(next);
			warnings.clear();
			warnedPlayers.removeAll(next.keySet());
			modified = time;
		} catch (NoSuchFileException e) {
			players = null;
			modified = null;
			warn("파일 없음");
		} catch (IOException | RuntimeException e) {
			modified = null;
			warn("읽기 실패: " + e.getClass().getSimpleName());
		}
	}

	private static String string(JsonObject object, String key, String fallback) {
		var value = object.get(key);
		if (value == null || value.isJsonNull()) return fallback;
		if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) throw new IllegalArgumentException();
		String text = value.getAsString();
		return text.isBlank() ? fallback : text;
	}

	private static int color(JsonObject object, String key) {
		var value = object.get(key);
		String hex = value != null && value.isJsonPrimitive() ? value.getAsString() : "";
		return hex.matches("#[0-9a-fA-F]{6}") ? Integer.parseInt(hex.substring(1), 16) : 0xFFFFFF;
	}

	record Profile(String nickname, String title, int titleColor, int chatColor) {
		static Profile parse(JsonObject entry) {
			String name = string(entry, "nickname", null);
			var title = entry.get("title");
			var object = title == null || title.isJsonNull() ? new JsonObject() : title.getAsJsonObject();
			return new Profile(name, string(object, "text", ""), color(object, "color"), color(entry, "chat_color"));
		}

		Component nicknameOnly() {
			return nickname == null ? null : Component.literal(nickname);
		}

		MutableComponent titlePrefix() {
			return title.isEmpty() ? Component.empty() : Component.literal("<" + title + "> ").withColor(titleColor);
		}

		Component tagName() {
			return nickname == null ? null : titlePrefix().append(Component.literal(nickname).withColor(0xFFFFFF));
		}
	}

	Profile lookup(UUID id) {
		var snapshot = players;
		if (snapshot == null) return null;
		var profile = snapshot.get(id.toString());
		if (profile == null) warnPlayer(id.toString(), "항목 없음");
		return profile;
	}

	Component tagName(UUID id) {
		var profile = lookup(id);
		return profile == null ? null : profile.tagName();
	}
}
