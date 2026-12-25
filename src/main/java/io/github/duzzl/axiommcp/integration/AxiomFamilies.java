package io.github.duzzl.axiommcp.integration;

import com.moulberry.axiom.block_maps.FamilyMap;
import com.moulberry.axiom.block_maps.HDVoxelMap;
import net.minecraft.core.BlockPos;
import net.minecraft.data.BlockFamilies;
import net.minecraft.data.BlockFamily;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Block families: Axiom's type replace (oak stairs → spruce stairs keeping shape properties) and the family members
 * of a block (vanilla block families plus Axiom's full/stair/slab association).
 */
public final class AxiomFamilies {
	private AxiomFamilies() {
	}

	/** Opaque handle of an Axiom family that can be a type-replace target. */
	public record Family(FamilyMap.AxiomBlockFamily family, Block base) {
	}

	/** The family whose base block is {@code block} (e.g. spruce_planks), or null if it cannot be a target. */
	public static Family forBase(Block block) {
		FamilyMap.AxiomBlockFamily family = FamilyMap.getFamilyForBase(block);
		return family == null ? null : new Family(family, block);
	}

	/** Whether Axiom knows a family the block belongs to (as base or variant). */
	public static boolean inFamily(Block block) {
		return FamilyMap.getFamilyFor(block) != null;
	}

	/**
	 * The block {@code existing} becomes when its material is switched to {@code target}'s family: same variant (stairs,
	 * slab, fence, ...) with copied properties. Client thread (reads the level for some variant conversions).
	 */
	public static BlockState typeReplace(BlockState existing, Family target, BlockPos pos, BlockGetter level) {
		return FamilyMap.typeReplace(existing, target.family(), pos, level);
	}

	/** Variant name to block for the vanilla family containing {@code block}, or an empty map. */
	public static Map<String, Block> vanillaFamily(Block block) {
		Map<String, Block> members = new LinkedHashMap<>();
		BlockFamily found = BlockFamilies.getAllFamilies()
				.filter(family -> family.getBaseBlock() == block || family.getVariants().containsValue(block))
				.findFirst().orElse(null);
		if (found != null) {
			members.put("base", found.getBaseBlock());
			found.getVariants().forEach((variant, member) -> members.put(variant.toString().toLowerCase(Locale.ROOT), member));
		}
		return members;
	}

	/** Axiom's full block / stair / slab triple for a block, or null. Used by its voxel tools. */
	public static Block[] fullStairSlab(Block block) {
		HDVoxelMap.HDVoxelBaseBlocks blocks = HDVoxelMap.getAssociatedBlocks(block);
		return blocks == null ? null : new Block[]{blocks.full(), blocks.stair(), blocks.slab()};
	}
}
