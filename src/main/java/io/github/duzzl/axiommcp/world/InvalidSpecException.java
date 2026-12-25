package io.github.duzzl.axiommcp.world;

import io.github.duzzl.mcpcore.tools.InvalidInputException;

/**
 * An argument the model sent cannot be used (unknown block, bad target, limit exceeded). The message is written for
 * the model and returned as a tool error.
 */
public class InvalidSpecException extends InvalidInputException {
	public InvalidSpecException(String message) {
		super(message);
	}
}
