package io.github.rcanbinici.replayer;

/** Stops the replay. The message is for the user, who sees no stack trace. */
class ReplayException extends RuntimeException {

	ReplayException(String message) {
		super(message);
	}

	ReplayException(String message, Throwable cause) {
		super(message, cause);
	}

}
