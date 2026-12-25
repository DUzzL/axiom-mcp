package io.github.duzzl.axiommcp.integration;

import com.moulberry.axiom.packets.AxiomServerboundSpawnEntity;
import com.moulberry.axiom.world_modification.undo.AdditionalUndoOperation;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * The undo step of {@code remove_display}. Axiom runs an entry's additional undo operation when the entry
 * is undone; this one sends Axiom's public spawn-entity packet with the full NBT each removed entity had, so it comes
 * back. Runs at most once (a redo of the removal does not delete again, so a second undo must not duplicate it).
 *
 * <p>Axiom keeps UUIDs of its own (version 8) form; other entities come back with a new UUID.
 */
final class RespawnEntitiesUndo implements AdditionalUndoOperation {
	/** One removed entity: its UUID, where it stood and its saved data (with "id"). */
	record Saved(UUID uuid, Vec3 position, float yaw, float pitch, CompoundTag tag) {
	}

	private final List<Saved> entities;

	RespawnEntitiesUndo(List<Saved> entities) {
		this.entities = new ArrayList<>(entities);
	}

	@Override
	public synchronized void perform() {
		if (entities.isEmpty()) {
			return;
		}
		List<AxiomServerboundSpawnEntity.SpawnEntry> entries = new ArrayList<>(entities.size());
		for (Saved saved : entities) {
			entries.add(new AxiomServerboundSpawnEntity.SpawnEntry(saved.uuid(), saved.position(), saved.yaw(), saved.pitch(), null,
					saved.tag().copy()));
		}
		entities.clear();
		new AxiomServerboundSpawnEntity(entries).send();
	}
}
