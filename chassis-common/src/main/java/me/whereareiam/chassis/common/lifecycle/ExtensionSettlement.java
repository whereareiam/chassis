package me.whereareiam.chassis.common.lifecycle;

import lombok.RequiredArgsConstructor;
import me.whereareiam.chassis.ExtensionContext;
import me.whereareiam.chassis.common.discovery.ExtensionDiscovery;
import me.whereareiam.chassis.common.loading.ExtensionClassLoader;
import me.whereareiam.chassis.common.loading.SharedLoads;
import me.whereareiam.chassis.common.resolution.DependencyResolver;
import me.whereareiam.chassis.exception.ExtensionException;
import me.whereareiam.chassis.model.ExtensionDescriptor;
import me.whereareiam.chassis.type.ExtensionState;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Starts what can start: hands the undecided and waiting extensions to the {@link DependencyResolver} with the running
 * ones, fails or waits what it says, and starts the rest in its order through the {@link ExtensionLauncher}.
 *
 * @param <C> the host's context
 * @param <F> the type the host reads its own fields of a descriptor into
 */
@RequiredArgsConstructor
public final class ExtensionSettlement<C extends ExtensionContext, F> {
	private final @NotNull ExtensionEntries<C, F> entries;
	private final @NotNull DependencyResolver resolver;
	private final @NotNull ExtensionLauncher<C, F> launcher;

	/**
	 * Starts what can start now. A failure to start leaves the extensions that need it waiting, which the next pass
	 * decides, so it repeats until a pass starts nothing.
	 */
	public void settle() {
		boolean progressed = true;
		while (progressed) progressed = settleOnce();
	}

	/**
	 * Prepares found extensions as their starts would, in the order of their dependencies, and starts none; each is
	 * prepared on the loaders its dependencies were prepared on, and all are closed again at the end.
	 *
	 * @param found the extensions of the folder
	 * @throws ExtensionException when one cannot be read, its dependencies cannot be met, or it cannot be prepared
	 */
	public void prepare(@NotNull List<ExtensionDiscovery.Found<F>> found) throws ExtensionException {
		Map<String, ExtensionDiscovery.Found<F>> byId = new LinkedHashMap<>();
		for (ExtensionDiscovery.Found<F> extension : found) {
			if (extension.failure() != null) throw extension.failure();
			byId.put(extension.descriptor().getId(), extension);
		}
		Map<String, ExtensionDescriptor> candidates = new LinkedHashMap<>();
		byId.forEach((id, extension) -> candidates.put(id, extension.descriptor()));

		DependencyResolver.Resolution resolution = resolver.resolve(candidates, Map.of(), Map.of());
		for (Map.Entry<String, String> failed : resolution.failed().entrySet())
			throw new ExtensionException(failed.getKey(), "'" + failed.getKey() + "' cannot be prepared: " + failed.getValue());
		for (Map.Entry<String, List<String>> waiting : resolution.waiting().entrySet())
			throw new ExtensionException(waiting.getKey(), "'" + waiting.getKey() + "' cannot be prepared without " + waiting.getValue());

		prepareInOrder(resolution.order(), byId);
	}

	private void prepareInOrder(List<String> order, Map<String, ExtensionDiscovery.Found<F>> byId) throws ExtensionException {
		Map<String, SharedLoads.Lease> prepared = new LinkedHashMap<>();
		try {
			for (String id : order) {
				ExtensionDescriptor descriptor = byId.get(id).descriptor();
				List<ExtensionClassLoader> dependencies = new ArrayList<>();
				for (ExtensionDescriptor.Dependency dependency : descriptor.getDependencies()) {
					SharedLoads.Lease loaded = prepared.get(dependency.getId());
					if (loaded != null) dependencies.add(loaded.loader());
				}
				prepared.put(id, launcher.prepare(byId.get(id).jar(), descriptor, dependencies));
			}
		} catch (ExtensionException failure) {
			closeAll(failure, prepared);
			throw failure;
		}

		Throwable closing = closeAll(null, prepared);
		if (closing != null)
			throw new ExtensionException(order.getLast(), "The prepared extensions did not close: " + closing, closing);
	}

	// Dependents first, as they were prepared on their dependencies' loaders.
	private static Throwable closeAll(Throwable failure, Map<String, SharedLoads.Lease> prepared) {
		List<AutoCloseable> closing = new ArrayList<>(prepared.values());
		Collections.reverse(closing);

		return LoadCleanup.closeAll(failure, closing.toArray(AutoCloseable[]::new));
	}

	private boolean settleOnce() {
		Map<String, ExtensionDescriptor> candidates = new LinkedHashMap<>();
		Map<String, ExtensionDescriptor> running = new LinkedHashMap<>();
		Map<String, String> unavailable = new LinkedHashMap<>();
		for (ExtensionEntries<C, F>.Entry entry : entries.all()) {
			switch (entry.current()) {
				case ENABLED -> running.put(entry.id(), entry.found.descriptor());
				case WAITING -> candidates.put(entry.id(), entry.found.descriptor());
				case DISABLED -> unavailable.put(entry.id(), "disabled");
				case FAILED -> unavailable.put(entry.id(), "failed");
			}
		}
		if (candidates.isEmpty()) return false;

		DependencyResolver.Resolution resolution = resolver.resolve(candidates, unavailable, running);
		resolution.failed().forEach((id, reason) -> entries.change(entries.entry(id), ExtensionState.FAILED, List.of(), new ExtensionException(id, reason)));
		resolution.waiting().forEach((id, reasons) -> entries.change(entries.entry(id), ExtensionState.WAITING, reasons, null));

		boolean started = false;
		for (String id : resolution.order()) started |= startWhenReady(entries.entry(id));

		return started;
	}

	// An earlier start in the same pass may have failed, so every required dependency is checked again.
	private boolean startWhenReady(ExtensionEntries<C, F>.Entry entry) {
		List<String> missing = missingDependencies(entry);
		if (missing.isEmpty()) return start(entry);

		entries.change(entry, ExtensionState.WAITING, missing, null);

		return false;
	}

	private List<String> missingDependencies(ExtensionEntries<C, F>.Entry entry) {
		List<String> missing = new ArrayList<>();
		for (ExtensionDescriptor.Dependency dependency : entry.found.descriptor().getDependencies()) {
			ExtensionEntries<C, F>.Entry target = entries.entry(dependency.getId());
			if (target != null && target.state == ExtensionState.ENABLED) continue;
			if (dependency.isOptional()) continue;

			String state = target == null || target.state == null ? "not installed" : target.state.name().toLowerCase();
			missing.add("'" + dependency.getId() + "' " + dependency.getVersion() + " (" + state + ")");
		}

		return missing;
	}

	private boolean start(ExtensionEntries<C, F>.Entry entry) {
		List<ExtensionClassLoader> dependencies = new ArrayList<>();
		for (ExtensionDescriptor.Dependency dependency : entry.found.descriptor().getDependencies()) {
			ExtensionEntries<C, F>.Entry target = entries.entry(dependency.getId());
			if (target != null && target.running != null) dependencies.add(target.running.loader());
		}

		try {
			entries.started(entry, launcher.start(entry.found.jar(), entry.found.descriptor(), entry.found.fields(), dependencies));

			return true;
		} catch (ExtensionException failure) {
			entries.change(entry, ExtensionState.FAILED, List.of(), failure);

			return false;
		}
	}
}
