package com.sharedfate.ops;

import com.google.gson.JsonObject;
import com.sharedfate.SharedFateMod;
import net.minecraft.network.chat.Component;

import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import java.util.*;

/** 라이브가 교체하는 파일을 읽기만 한다. 빈 결과는 바닐라 표시를 뜻한다. */
final class OpsProfiles {
	private final Path path;
	private final Set<String> warnings = new HashSet<>();
	private FileTime modified;
	private JsonObject players;

	OpsProfiles(Path path) {
		this.path = path;
	}

	private void warn(String reason) {
		if (warnings.add(reason)) SharedFateMod.LOGGER.warn("[OPS] 프로필 {}: {}", path, reason);
	}

	void reload(boolean force) {
		try {
			FileTime time = Files.getLastModifiedTime(path);
			if (!force && time.equals(modified)) return;
			modified = time;
			players = null;
			var root = OpsConfig.JSON.fromJson(Files.readString(path), JsonObject.class);
			if (root == null || !root.has("schema_version") || !"1".equals(root.get("schema_version").toString())) {
				warn("지원하지 않는 schema_version");
				return;
			}
			players = Objects.requireNonNull(root.getAsJsonObject("players"));
		} catch (IOException | RuntimeException e) {
			players = null;
			modified = null;
			warn(e instanceof NoSuchFileException ? "파일 없음" : "읽기 실패: " + e.getClass().getSimpleName());
		}
	}

	private static String string(JsonObject object, String key, String fallback) {
		var value = object.get(key);
		if (value == null || value.isJsonNull()) return fallback;
		if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) throw new IllegalArgumentException();
		String text = value.getAsString();
		return text.isBlank() ? fallback : text;
	}

	Component display(UUID id, String vanilla) {
		if (players == null) return null;
		try {
			JsonObject entry = players.getAsJsonObject(id.toString());
			if (entry == null) {
				warn("항목 없음: " + id);
				return null;
			}
			String name = string(entry, "nickname", string(entry, "name", vanilla));
			var title = entry.get("title");
			if (title == null || title.isJsonNull()) return Component.literal(name).withColor(0xFFFFFF);
			var object = title.getAsJsonObject();
			String text = string(object, "text", "");
			if (text.isEmpty()) return Component.literal(name).withColor(0xFFFFFF);
			var color = object.get("color");
			String hex = color != null && color.isJsonPrimitive() ? color.getAsString() : "";
			int rgb = hex.matches("#[0-9a-fA-F]{6}") ? Integer.parseInt(hex.substring(1), 16) : 0xFFFFFF;
			return Component.literal("<" + text + ">").withColor(rgb)
					.append(Component.literal(" " + name).withColor(0xFFFFFF));
		} catch (RuntimeException e) {
			warn("잘못된 항목: " + id);
			return null;
		}
	}
}
