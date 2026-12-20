package com.sharedfate.ops;

import java.time.Clock;

final class OpsTimers {
	private final Clock clock;
	private final OpsConfig config;
	private Long firstArrival, emptySince, sent;

	OpsTimers(Clock clock, OpsConfig config) {
		this.clock = clock;
		this.config = config;
	}

	void arrive() {
		if (firstArrival == null) firstArrival = clock.millis();
		emptySince = null;
	}

	boolean start(int present, int assigned) {
		return present > 0 && (present == assigned || firstArrival != null
				&& clock.millis() >= firstArrival + config.arrivalWaitSeconds * 1000L);
	}

	Long cancellation(long assignedAt) {
		long deadline = assignedAt + config.noShowCancelSeconds * 1000L;
		return firstArrival == null && clock.millis() >= deadline ? deadline : null;
	}

	void empty() {
		if (emptySince == null) emptySince = clock.millis();
	}

	Long abandonment() {
		return emptySince != null && clock.millis() >= emptySince + config.abandonSeconds * 1000L
				? emptySince : null;
	}

	void sent() { sent = clock.millis(); }

	boolean canStop(boolean empty) {
		return empty || sent != null && clock.millis() >= sent + config.leaveToLiveWaitSeconds * 1000L;
	}
}
