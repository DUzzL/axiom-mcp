package io.github.duzzl.axiommcp.lua;

/**
 * The running sandbox's limits as seen by library wrappers ({@link SandboxStrings}, {@link SandboxTables}). Library
 * functions run in Java and count as one VM instruction whatever their size, so the wrappers report their real work
 * here before they start. Each method throws the sandbox's uncatchable abort when a limit is reached.
 */
interface RunMeter {
	/** No limits (runs without the instruction hook). */
	RunMeter NONE = new RunMeter() {
		@Override
		public void checkpoint() {
		}

		@Override
		public void charge(long instructions) {
		}

		@Override
		public void checkHeap() {
		}
	};

	/** Stops the run when it was cancelled, timed out or its deadline has passed. */
	void checkpoint();

	/** Adds {@code instructions} to the instruction count (work proportional to the call's size), then {@link #checkpoint}. */
	void charge(long instructions);

	/** Stops the run when the heap is nearly full. Call before a call that allocates a lot at once. */
	void checkHeap();
}
