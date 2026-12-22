package me.whereareiam.chassis.common.loading;

import lombok.RequiredArgsConstructor;
import me.whereareiam.chassis.ExtensionPreparation;
import org.jetbrains.annotations.NotNull;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The extension jars that are loaded, each in one class loader for every host that runs it. A host that runs its
 * extensions several times over, such as once for each server a bot serves, makes a
 * {@link me.whereareiam.chassis.common.ChassisHost} for each and gives all of them the same loads: each host keeps
 * its own states, contexts, instances and services, and the classes and libraries of an extension are in memory once.
 *
 * <pre>{@code
 * SharedLoads loads = new SharedLoads();
 * HostOptions first = options("first").loads(loads).build();
 * HostOptions second = options("second").loads(loads).build();
 * }</pre>
 *
 * <p>Two hosts share a load only when it would be the same for both: the same content of the jar, the same export
 * layer and preparation, and the same loaders of its dependencies and peers. So a jar replaced and reloaded in one
 * host runs there in a new loader, while the other keeps the earlier one until it reloads too. A load is closed when
 * the last host that runs it stops it.</p>
 */
public final class SharedLoads {
	private final Map<Source, Held> held = new HashMap<>();

	/**
	 * Takes the load of a source, opening it when no host runs it yet.
	 *
	 * @param source  what the load is made of
	 * @param opening makes the load
	 * @return the load, for the taker to close when its extension stops
	 * @throws Exception what the opening throws; nothing is kept then
	 */
	public synchronized @NotNull Lease take(@NotNull Source source, @NotNull Opening opening) throws Exception {
		Held load = held.get(source);
		if (load == null) {
			load = new Held(source, opening.open());
			held.put(source, load);
		}
		load.takers++;

		return new Lease(this, load);
	}

	private synchronized void giveBack(Held load) throws Exception {
		if (--load.takers > 0) return;

		held.remove(load.source);
		load.opened.closing().close();
	}

	/**
	 * What a load is made of; loads of equal sources are the same.
	 *
	 * @param fingerprint  the content of the jar, by {@link JarFingerprint}
	 * @param exportLayer  the packages the extension sees of the host
	 * @param preparation  what prepares its loader
	 * @param dependencies the loaders of its dependencies that run
	 * @param peers        the packages it names of the platform's peers
	 */
	public record Source(
			@NotNull String fingerprint,
			@NotNull ExportLayer exportLayer,
			@NotNull ExtensionPreparation preparation,
			@NotNull List<ExtensionClassLoader> dependencies,
			@NotNull List<ExtensionClassLoader.PeerPackages> peers
	) {
	}

	/**
	 * A load as it was opened.
	 *
	 * @param loader  its class loader
	 * @param closing closes the loader and all that was made with it
	 */
	public record Opened(@NotNull ExtensionClassLoader loader, @NotNull AutoCloseable closing) {
	}

	/**
	 * Makes a load.
	 */
	@FunctionalInterface
	public interface Opening {
		/**
		 * Opens the load.
		 *
		 * @return the load
		 * @throws Exception when it cannot be opened; what was made is undone
		 */
		@NotNull Opened open() throws Exception;
	}

	/**
	 * One host's hold on a load. Closing it a second time does nothing.
	 */
	@RequiredArgsConstructor
	public static final class Lease implements AutoCloseable {
		private final @NotNull SharedLoads loads;
		private final @NotNull Held load;
		private boolean closed;

		/**
		 * Returns the load's class loader.
		 *
		 * @return the loader, shared by every host that holds the load
		 */
		public @NotNull ExtensionClassLoader loader() {
			return load.opened.loader();
		}

		@Override
		public void close() throws Exception {
			synchronized (loads) {
				if (closed) return;

				closed = true;
				loads.giveBack(load);
			}
		}
	}

	@RequiredArgsConstructor
	private static final class Held {
		private final @NotNull Source source;
		private final @NotNull Opened opened;
		private int takers;
	}
}
