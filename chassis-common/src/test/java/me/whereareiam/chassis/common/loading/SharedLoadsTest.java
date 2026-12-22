package me.whereareiam.chassis.common.loading;

import me.whereareiam.chassis.ExtensionContext;
import me.whereareiam.chassis.ExtensionFactory;
import me.whereareiam.chassis.ExtensionPreparation;
import me.whereareiam.chassis.common.ChassisHost;
import me.whereareiam.chassis.common.Greeting;
import me.whereareiam.chassis.common.HostOptions;
import me.whereareiam.chassis.common.TestModule;
import me.whereareiam.chassis.model.Version;
import me.whereareiam.chassis.platform.Platform;
import me.whereareiam.chassis.platform.PlatformPeer;
import me.whereareiam.chassis.service.ServiceKey;
import me.whereareiam.chassis.testing.ExtensionJar;
import me.whereareiam.chassis.testing.LeakCheck;
import me.whereareiam.chassis.type.ExtensionState;
import org.example.dependent.DependentModule;
import org.example.greeting.GreetingModule;
import org.example.greeting.Shared;
import org.example.secret.Secret;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.ref.WeakReference;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SharedLoadsTest {
	private static final String DESCRIPTOR = "test-module.yml";

	@TempDir
	Path folder;

	private final List<String> prepared = new ArrayList<>();
	private final ExtensionPreparation preparation = loader -> {
		prepared.add("prepared " + loader.descriptor().getId());

		return () -> prepared.add("closed " + loader.descriptor().getId());
	};
	private final ExportLayer layer = new ExportLayer(getClass().getClassLoader(), List.of("me.whereareiam.chassis"));
	private final SharedLoads loads = new SharedLoads();
	private ChassisHost<ExtensionContext, Void> first;
	private ChassisHost<ExtensionContext, Void> second;

	@BeforeEach
	void makeHosts() throws Exception {
		greeting("1.4.0");
		first = host("first", loads);
		second = host("second", loads);
	}

	@AfterEach
	void stopHosts() {
		first.stop();
		second.stop();
	}

	@Test
	void hostsOfTheSameLoadsRunAnExtensionInOneLoaderPreparedOnceWithInstancesOfTheirOwn() throws Exception {
		first.start();
		second.start();

		assertSame(first.classLoader("greeting"), second.classLoader("greeting"));
		assertNotSame(first.instance("greeting").orElseThrow(), second.instance("greeting").orElseThrow());
		assertEquals(List.of("prepared greeting"), prepared);
	}

	@Test
	void anExtensionTurnedOffInOneHostRunsOnInTheOtherAndItsLoadClosesWithTheLast() throws Exception {
		first.start();
		second.start();
		WeakReference<ClassLoader> loader = new WeakReference<>(first.classLoader("greeting"));

		first.disable("greeting");

		assertEquals(ExtensionState.DISABLED, first.find("greeting").orElseThrow().getState());
		assertEquals(ExtensionState.ENABLED, second.find("greeting").orElseThrow().getState());
		assertTrue(greetingOf(first).isEmpty());
		assertTrue(greetingOf(second).isPresent());
		assertEquals(List.of("prepared greeting"), prepared);

		second.stop();

		assertEquals(List.of("prepared greeting", "closed greeting"), prepared);
		assertTrue(LeakCheck.collected(loader, Duration.ofSeconds(10)), "the shared loader was not collected");
	}

	@Test
	void aJarReplacedAndReloadedInOneHostLeavesTheOtherOnTheEarlierLoad() throws Exception {
		first.start();
		second.start();
		ClassLoader earlier = second.classLoader("greeting");
		// Replaced as an update does it: another file under the name, the opened one untouched.
		Files.delete(folder.resolve("modules/greeting.jar"));
		greeting("1.5.0");

		first.reload("greeting");

		assertNotSame(earlier, first.classLoader("greeting"));
		assertSame(earlier, second.classLoader("greeting"));

		second.reload("greeting");

		assertSame(first.classLoader("greeting"), second.classLoader("greeting"));
		assertEquals(List.of("prepared greeting", "prepared greeting", "closed greeting"), prepared);
	}

	@Test
	void disablingADependencyInOneHostLeavesItsDependentRunningInTheOther() throws Exception {
		ExtensionJar.of(DESCRIPTOR, """
				id: dependent
				version: 1.0.0
				main: org.example.dependent.DependentModule
				dependencies:
				  - id: greeting
				    version: "^1"
				""").with(DependentModule.class).write(folder.resolve("modules/dependent.jar"));
		first.start();
		second.start();
		assertSame(first.classLoader("dependent"), second.classLoader("dependent"));

		first.disable("greeting");

		assertNull(first.classLoader("dependent"));
		assertEquals(ExtensionState.ENABLED, second.find("dependent").orElseThrow().getState());
	}

	@Test
	void hostsWithLoadsOfTheirOwnShareNothing() throws Exception {
		second = host("second", new SharedLoads());
		first.start();
		second.start();

		assertNotSame(first.classLoader("greeting"), second.classLoader("greeting"));
	}

	@Test
	void aLoadThatCannotBeOpenedIsNotKept() throws Exception {
		SharedLoads.Source source = new SharedLoads.Source("fingerprint", layer, preparation, List.of(), List.of());
		try {
			loads.take(source, () -> {
				throw new IllegalStateException("no library");
			});
		} catch (IllegalStateException expected) {
			prepared.add(expected.getMessage());
		}
		ExtensionClassLoader loader = new ExtensionClassLoader("greeting", folder.toUri().toURL(), layer, List.of(), List.of(), List.of());

		SharedLoads.Lease lease = loads.take(source, () -> new SharedLoads.Opened(loader, () -> prepared.add("closed")));
		lease.close();
		lease.close();

		assertEquals(List.of("no library", "closed"), prepared);
	}

	private static Optional<Greeting> greetingOf(ChassisHost<ExtensionContext, Void> host) {
		return host.services().find(ServiceKey.of(Greeting.class));
	}

	private void greeting(String version) throws Exception {
		ExtensionJar.of(DESCRIPTOR, """
				id: greeting
				version: %s
				main: org.example.greeting.GreetingModule
				exports: [org.example.greeting]
				""".formatted(version)).with(GreetingModule.class, Shared.class, Secret.class).write(folder.resolve("modules/greeting.jar"));
	}

	private ChassisHost<ExtensionContext, Void> host(String name, SharedLoads shared) {
		HostOptions options = HostOptions.builder()
				.kind("module")
				.folder(folder.resolve("modules"))
				.descriptorFile(DESCRIPTOR)
				.dataFolder(folder.resolve(name))
				.selectionFile(folder.resolve(name + ".yml"))
				.hostVersion(Version.parse("1.2.0"))
				.platform(new NoPeers())
				.exportLayer(layer)
				.preparation(preparation)
				.loads(shared)
				.build();

		return new ChassisHost<>(options, TestModule.class, base -> base, ExtensionFactory.CONSTRUCTOR);
	}

	private static final class NoPeers implements Platform {
		@Override
		public @NotNull String name() {
			return "test";
		}

		@Override
		public @NotNull Optional<PlatformPeer> peer(@NotNull String id) {
			return Optional.empty();
		}
	}
}
