package com.sharedfate.ops;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.Strictness;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

public final class OpsConfig {
	private static volatile boolean loadedVoiceGroups;

	OpsConfig() {}

	public static boolean voiceGroupsEnabled() {
		return loadedVoiceGroups;
	}

	static final Gson JSON = new GsonBuilder().setStrictness(Strictness.STRICT)
			.serializeNulls().setPrettyPrinting().create();

	boolean enabled;
	boolean testCommands;
	private static volatile boolean loadedTestCommands;

	public static boolean testCommandsEnabled() {
		return OpsMode.enabled && loadedTestCommands;
	}
	String instance = "fate1";
	String profilesFile;
	String assignDir = "daepoong/assign";
	String resultDir = "daepoong/results";
	String statusFile = "daepoong/status.json";
	String liveServerName = "live";
	int arrivalWaitSeconds = 90;
	int noShowCancelSeconds = 90;
	int abandonSeconds = 300;
	int leaveToLiveWaitSeconds = 10;
	int assignMaxAgeSeconds = 600;
	boolean requireExactVersion = true;
	boolean voiceGroups = true;
	int pregenerateRadiusChunks;

	static OpsConfig load(Path root) throws IOException {
		Path path = root.resolve("config/sharedfate-ops.json");
		if (Files.notExists(path)) {
			Files.createDirectories(path.getParent());
			Files.writeString(path, JSON.toJson(new OpsConfig()), java.nio.file.StandardOpenOption.CREATE_NEW);
		}
		OpsConfig config = JSON.fromJson(Files.readString(path), OpsConfig.class);
		if (config == null || config.instance == null || config.instance.isBlank()
				|| config.liveServerName == null || config.liveServerName.isBlank()
				|| config.arrivalWaitSeconds < 0 || config.noShowCancelSeconds < 0
				|| config.abandonSeconds < 0 || config.leaveToLiveWaitSeconds < 0
				|| config.assignMaxAgeSeconds < 0 || config.pregenerateRadiusChunks < 0) {
			throw new IOException("운영 모드 설정값 오류: " + path);
		}
		loadedVoiceGroups = config.voiceGroups;
		loadedTestCommands = config.testCommands;
		return config;
	}
}
