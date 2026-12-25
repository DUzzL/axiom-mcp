package io.github.duzzl.axiommcp.integration;

import com.moulberry.axiom.mask.CmdStringConverter;
import com.moulberry.axiom.mask.MaskContext;
import com.moulberry.axiom.mask.MaskElement;
import com.moulberry.axiom.mask.MaskElementOptimizer;
import io.github.duzzl.axiommcp.world.InvalidSpecException;
import net.minecraft.world.level.Level;

/**
 * Axiom's mask language, compiled with Axiom's own parser and evaluated with our own {@link MaskContext} on the client
 * level. Independent of the user's tool masks ({@code MaskManager}) and of the editor UI.
 */
public final class AxiomMasks {
	public static final int MAX_LENGTH = 2000;

	/** Short reference for tool descriptions; every example here is parsed by the game test. */
	public static final String SYNTAX = "Axiom mask expression, evaluated at each position. Terms: block=<b>, block!=<b>, "
			+ "above=<b> (block above), below=<b>, neighbor=<b> (any of the 6 neighbours), adjacent=<b>, near=<b> or near(3)=<b> "
			+ "(within radius), where <b> is a block id with optional properties, a tag #minecraft:logs, or a list [stone,dirt]; "
			+ "biome=plains; x/y/z compared with = != < <= > >= (e.g. y>=64); angle>=60 (direction of the open side in degrees from the 5x5x5 neighbourhood: 90 = flat ground, 0 = vertical wall, negative = overhang); sky "
			+ "(can see the sky); surface (solid block next to air); selected (inside the user's current Axiom selection); "
			+ "offset(dx,dy,dz){ mask } (test at an offset position). Combine with & (and), | (or), ! (not) and parentheses. "
			+ "Examples: \"above=air & angle>=60\" (gentle ground), \"block=#minecraft:leaves | block=[grass_block,dirt]\", \"!sky & y<60\".";

	private AxiomMasks() {
	}

	/** A compiled mask bound to one level. Not thread-safe; client thread only. */
	public static final class Compiled {
		private final MaskElement element;
		private final MaskContext context;
		private final String source;

		private Compiled(MaskElement element, MaskContext context, String source) {
			this.element = element;
			this.context = context;
			this.source = source;
		}

		public boolean test(int x, int y, int z) {
			context.setPosition(x, y, z);
			return element.test(context);
		}

		public String source() {
			return source;
		}

		/** The compiled element, for Axiom cores that take a mask and evaluate it with their own context. */
		public MaskElement element() {
			return element;
		}
	}

	/**
	 * Compiles a mask on the client thread. A fresh context per call: it caches heightmaps and distance fields.
	 *
	 * @throws InvalidSpecException with Axiom's parser message and the position of the problem
	 */
	public static Compiled compile(String expression, Level level) {
		if (expression.length() > MAX_LENGTH) {
			throw new InvalidSpecException("mask is longer than " + MAX_LENGTH + " characters");
		}
		MaskElement element;
		try {
			element = MaskElementOptimizer.optimizeStatic(CmdStringConverter.fromCmdString(expression));
		} catch (CmdStringConverter.CmdStringParseException e) {
			int start = Math.max(0, Math.min(expression.length(), e.start));
			throw new InvalidSpecException("Invalid mask at character " + start + " ('" + expression.substring(start,
					Math.min(expression.length(), start + 20)) + "'): " + e.message + ". " + SYNTAX);
		} catch (RuntimeException e) {
			throw new InvalidSpecException("Invalid mask '" + expression + "': " + e.getMessage() + ". " + SYNTAX);
		}
		return new Compiled(element, new MaskContext(level), expression);
	}
}
