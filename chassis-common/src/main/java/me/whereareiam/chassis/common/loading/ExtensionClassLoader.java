package me.whereareiam.chassis.common.loading;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.net.MalformedURLException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.function.BiFunction;

/**
 * One extension's class loader: its jar, over the export layer, the exported classes of the extensions it depends on,
 * and the packages it names of the platform's peers. A class is looked for in the export layer first, then in the
 * packages it names of each peer, then in the exported packages of each dependency, then in the jar and the jars a
 * preparation added, so an extension cannot replace a class the host, a peer it names or a dependency provides, and
 * sees of a dependency only what that dependency exports. A resource is looked for in the same order, so a class read as
 * a file, as Spring's scanning does, comes from where the class comes.
 */
public final class ExtensionClassLoader extends URLClassLoader {
	static {
		registerAsParallelCapable();
	}

	private final @NotNull List<String> exports;
	private final @NotNull List<ExtensionClassLoader> dependencies;
	private final @NotNull List<PeerPackages> peers;

	/**
	 * Makes the loader.
	 *
	 * @param id           the extension's id, which names the loader
	 * @param jar          the extension's jar
	 * @param layer        the host's export layer
	 * @param exports      the packages the extension exports to its dependents, each with its subpackages
	 * @param dependencies the loaders of the extensions it depends on that are enabled
	 * @param peers        the packages it names of the platform's peers that are loaded, each with the peer's loader
	 */
	public ExtensionClassLoader(
			@NotNull String id,
			@NotNull URL jar,
			@NotNull ExportLayer layer,
			@NotNull List<String> exports,
			@NotNull List<ExtensionClassLoader> dependencies,
			@NotNull List<PeerPackages> peers
	) {
		super("chassis-extension:" + id, new URL[]{jar}, layer);
		this.exports = exports.stream().map(name -> name + ".").toList();
		this.dependencies = List.copyOf(dependencies);
		this.peers = List.copyOf(peers);
	}

	/**
	 * Adds a jar after the extension's own, such as a library a preparation loads for it.
	 *
	 * @param jar the jar to add
	 */
	public void addJar(@NotNull Path jar) {
		try {
			addURL(jar.toUri().toURL());
		} catch (MalformedURLException e) {
			throw new IllegalArgumentException(jar + " cannot be read as a class path entry", e);
		}
	}

	@Override
	protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
		synchronized (getClassLoadingLock(name)) {
			Class<?> found = findLoadedClass(name);
			if (found == null) found = fromParent(name);
			// A package the extension names of a peer is the peer's, and a package a dependency exports is the
			// dependency's, as the host's exported packages are the host's: a copy in this jar is never used, so objects
			// of them pass between the two.
			if (found == null) found = fromPeers(name);
			if (found == null) found = fromDependencies(name, ExtensionClassLoader::exportedClass);
			if (found == null) found = ownClass(name);
			if (found == null) throw new ClassNotFoundException(name);

			if (resolve) resolveClass(found);

			return found;
		}
	}

	@Override
	public @Nullable URL getResource(String name) {
		URL found = getParent().getResource(name);
		if (found == null) found = peerResource(name);
		if (found == null) found = fromDependencies(name, ExtensionClassLoader::exportedResource);
		if (found == null) found = findResource(name);

		return found;
	}

	@Override
	public Enumeration<URL> getResources(String name) throws IOException {
		List<URL> found = new ArrayList<>(Collections.list(getParent().getResources(name)));
		for (PeerPackages peer : peers)
			if (peer.names(name)) found.addAll(Collections.list(peer.loader().getResources(name)));
		for (ExtensionClassLoader dependency : dependencies) found.addAll(dependency.exportedResources(name));
		found.addAll(Collections.list(findResources(name)));

		return Collections.enumeration(found);
	}

	private @Nullable URL peerResource(String name) {
		for (PeerPackages peer : peers) {
			if (!peer.names(name)) continue;

			URL found = peer.loader().getResource(name);
			if (found != null) return found;
		}

		return null;
	}

	// A resource of an exported package of this jar, or of what a dependency exports, directly or through its own.
	private @Nullable URL exportedResource(String name) {
		URL own = exports(name) ? findResource(name) : null;
		if (own != null) return own;

		return fromDependencies(name, ExtensionClassLoader::exportedResource);
	}

	private List<URL> exportedResources(String name) throws IOException {
		List<URL> found = new ArrayList<>();
		if (exports(name)) found.addAll(Collections.list(findResources(name)));
		for (ExtensionClassLoader dependency : dependencies) found.addAll(dependency.exportedResources(name));

		return found;
	}

	// A class of an exported package of this jar, or of what a dependency exports, directly or through its own.
	private @Nullable Class<?> exportedClass(String name) {
		synchronized (getClassLoadingLock(name)) {
			Class<?> own = exports(name) ? ownClass(name) : null;
			if (own != null) return own;

			return fromDependencies(name, ExtensionClassLoader::exportedClass);
		}
	}

	private @Nullable Class<?> ownClass(String name) {
		Class<?> loaded = findLoadedClass(name);
		if (loaded != null) return loaded;
		try {
			return findClass(name);
		} catch (ClassNotFoundException missing) {
			return null;
		}
	}

	private <T> @Nullable T fromDependencies(String name, BiFunction<ExtensionClassLoader, String, @Nullable T> exported) {
		for (ExtensionClassLoader dependency : dependencies) {
			T found = exported.apply(dependency, name);
			if (found != null) return found;
		}

		return null;
	}

	private @Nullable Class<?> fromParent(String name) {
		try {
			return getParent().loadClass(name);
		} catch (ClassNotFoundException notThere) {
			return null;
		}
	}

	private @Nullable Class<?> fromPeers(String name) {
		for (PeerPackages peer : peers) {
			if (!peer.names(name)) continue;
			try {
				return peer.loader().loadClass(name);
			} catch (ClassNotFoundException notThere) {
				// Another peer may hold the same package.
			}
		}

		return null;
	}

	/**
	 * Packages of a platform's peer an extension loads from that peer's own class loader.
	 *
	 * @param loader   the peer's class loader
	 * @param packages the packages, each with its subpackages
	 */
	public record PeerPackages(@NotNull ClassLoader loader, @NotNull List<String> packages) {
		/**
		 * Makes the packages.
		 *
		 * @param loader   the peer's class loader
		 * @param packages the packages, each with its subpackages
		 */
		public PeerPackages {
			packages = packages.stream().map(name -> name.endsWith(".") ? name : name + ".").toList();
		}

		// Whether a class name or a resource path lies in one of the packages.
		private boolean names(String name) {
			String dotted = name.replace('/', '.');
			for (String prefix : packages)
				if (dotted.startsWith(prefix)) return true;

			return false;
		}
	}

	// Whether a class name or a resource path lies in a package this jar exports.
	private boolean exports(String name) {
		String dotted = name.replace('/', '.');
		for (String prefix : exports)
			if (dotted.startsWith(prefix)) return true;

		return false;
	}
}
