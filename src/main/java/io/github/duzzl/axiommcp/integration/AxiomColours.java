package io.github.duzzl.axiommcp.integration;

import com.moulberry.axiom.block_maps.BlockColourMap;
import com.moulberry.axiom.utils.OkLabColourUtils;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/**
 * Block colours from Axiom's colour map: average texture colour of every block in Axiom's OkLab space (L 0..100,
 * a and b scaled by 127.5), and nearest-colour lookups. Client thread only (the first call computes the map from
 * the loaded textures, which takes a moment).
 */
public final class AxiomColours {
	public static final int SOLID = BlockColourMap.FLAG_SOLID;
	public static final int OPAQUE = BlockColourMap.FLAG_OPAQUE;
	public static final int FULL_CUBE = BlockColourMap.FLAG_FULL_CUBE;
	public static final int SAME_TEXTURE = BlockColourMap.FLAG_SAME_TEXTURE;
	public static final int NO_ORES = BlockColourMap.FLAG_NO_ORES;
	public static final int NO_GLAZED_TERRACOTTA = BlockColourMap.FLAG_NO_GLAZED_TERRACOTTA;
	public static final int NO_BLOCK_ENTITIES = BlockColourMap.FLAG_NO_TILE_ENTITIES;

	private AxiomColours() {
	}

	/** Lab colour of a block, or null when Axiom has none (e.g. air, invisible blocks). */
	public static double[] lab(Block block) {
		Vec3 lab = BlockColourMap.getLab(block);
		return lab == null ? null : new double[]{lab.x, lab.y, lab.z};
	}

	public static double[] rgbToLab(int rgb) {
		double[] lab = new double[3];
		OkLabColourUtils.rgb2lab((rgb >> 16) & 0xFF, (rgb >> 8) & 0xFF, rgb & 0xFF, lab);
		return lab;
	}

	public static int labToRgb(double[] lab) {
		return OkLabColourUtils.lab2rgb(lab[0], lab[1], lab[2]);
	}

	/** The {@code count} blocks closest in colour, nearest first, among blocks passing all {@code flags}. */
	public static List<BlockState> nearest(double[] lab, int flags, int count) {
		return BlockColourMap.getNearestLabN(lab[0], lab[1], lab[2], flags, count);
	}
}
