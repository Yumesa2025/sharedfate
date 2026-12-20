package com.sharedfate.ops;

import java.util.function.LongSupplier;

final class OpsTimers {
	private final LongSupplier nanos;
	private final OpsConfig config;
	private final long accepted;
	private Long firstArrival, emptySince, sent;

	OpsTimers(LongSupplier nanos, OpsConfig config) {
		this.nanos = nanos;
		this.config = config;
		accepted = nanos.getAsLong();
	}

	private boolean elapsed(long since, int seconds) {
		return nanos.getAsLong() - since >= seconds * 1_000_000_000L;
	}

	void arrive() {
		if (firstArrival == null) firstArrival = nanos.getAsLong();
		emptySince = null;
	}

	boolean start(int present, int assigned) {
		return present > 0 && (present == assigned || firstArrival != null
				&& elapsed(firstArrival, config.arrivalWaitSeconds));
	}

	boolean cancel(int present) {
		return firstArrival == null ? elapsed(accepted, config.noShowCancelSeconds)
				: present == 0 && elapsed(firstArrival, config.arrivalWaitSeconds);
	}

	void empty() {
		if (emptySince == null) emptySince = nanos.getAsLong();
	}

	boolean abandoned() {
		return emptySince != null && elapsed(emptySince, config.abandonSeconds);
	}

	void sent() { sent = nanos.getAsLong(); }

	boolean canStop(boolean empty) {
		return empty || sent != null && elapsed(sent, config.leaveToLiveWaitSeconds);
	}
}
