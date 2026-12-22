---
title: Modules
description: How the repository is laid out, which module owns what, and how a host's extensions move through Chassis.
---

## Module map

| Module | Directory | Owns |
| --- | --- | --- |
| `chassis-api` | `chassis-api/` | The contracts hosts and extensions compile against: `Extension`, `ExtensionContext`, `ExtensionFactory`, `ExtensionPreparation`, `ExtensionTransformer`, `Extensions`, `Services`, `Platform`, descriptors, versions, states, events and exceptions. No behavior beyond parsing versions and ranges. |
| `chassis-common` | `chassis-common/` | The standard host, `ChassisHost`, and everything it runs: discovery, resolution, loading, lifecycle, services and the selection file. |
| `chassis-adapter-guice` | `chassis-adapter-guice/` | `GuiceExtensionFactory`. Guice is `compileOnly`; the host ships it. |
| `chassis-adapter-spring` | `chassis-adapter-spring/` | `SpringExtensionFactory`, a child context of the host's per extension with the beans its dependencies export; `ExtensionBeans` tells an extension's own beans from those. Spring is `compileOnly`; the host ships it. |
| `chassis-adapter-attache` | `chassis-adapter-attache/` | `AttacheLibraries`, the preparation that loads an extension's declared libraries into its loader. Attache is `compileOnly`; the host ships it. |
| `platform-neoforge` | `chassis-platform/type/platform-neoforge/` | `NeoForgePlatform`. NeoForge's loader is `compileOnly`. |
| `platform-bukkit` | `chassis-platform/type/platform-bukkit/` | `BukkitPlatform`. Spigot's API is `compileOnly`. |
| `platform-velocity` | `chassis-platform/type/platform-velocity/` | `VelocityPlatform`. Velocity 3's API is `compileOnly`; Velocity 4 keeps the methods it uses. |
| `chassis-testing` | `chassis-testing/` | `ExtensionJar` and `LeakCheck` for hosts' tests. |

Outside their tests, the other modules depend on `chassis-api` and on no other module of Chassis; `chassis-common` reads YAML through Configura. Every module is published under `me.whereareiam.chassis`.

Not in the repository yet: platforms for Bukkit, Velocity and BungeeCord.

`build-logic/` holds the Gradle conventions. `module-java` sets the group, the Java 21 toolchain, Lombok, JetBrains annotations, JUnit, and sources and Javadoc jars; `module-api` is `module-java` with publication, for `chassis-api`; `packaging-publication` publishes a module to Maven. A published module that is not the API applies `module-java` and `packaging-publication`.

## Inside `chassis-common`

| Package | Class | Role |
| --- | --- | --- |
| `common` | `ChassisHost` | The door: implements `Extensions`, makes every change under one lock, keeps the selection file, and routes each operation to `lifecycle`. |
| `common` | `HostOptions` | What the host tells Chassis. |
| `common` | `SelectionFile` | Reads and writes the list of turned-off ids. |
| `common.context` | `ContextFactory`, `FieldsContextFactory` | Make a host's context of one load, the second with the host's fields of the descriptor. The launcher takes the second; a host's plain factory is turned into it. |
| `common.discovery` | `ExtensionDiscovery`, `DescriptorReader` | List the jars of the folder and read and check each descriptor. A jar that cannot be read becomes a `Found` with a failure, never an exception. |
| `common.resolution` | `DependencyResolver` | Decides, without side effects, which candidates fail, which wait and in which order the rest start. |
| `common.loading` | `ExportLayer`, `ExtensionClassLoader`, `JarTransformation` | The host's transformers of extension jars, with their kept results. The parent loader with the host's exports, and one loader per extension: export layer, own jar and the jars a preparation added, the packages its dependencies export. |
| `common.loading` | `SharedLoads`, `JarFingerprint` | The loads that are open, by what they are made of, each closed when its last host gives it back; a jar is known by its content. |
| `common.lifecycle` | `ExtensionEntries` | Every installed extension: jar, descriptor, state, what runs in start order. Decides nothing. |
| `common.lifecycle` | `ExtensionEvents` | Tells each change to the listeners, and logs what an administrator acts on. |
| `common.lifecycle` | `ExtensionSettlement` | Starts what can start: asks the resolver, fails or waits what it says, starts the rest in order. |
| `common.lifecycle` | `ExtensionControl` | What an administrator does: installs new jars, enables, disables, reloads, looks at extensions again, stops them dependents first. |
| `common.lifecycle` | `ExtensionLauncher`, `LoadCleanup` | Starts and stops one extension, and closes what a load made, also when a start fails. Keeps no state. |
| `common.lifecycle` | `LoadedContext` | The base context of one load. It keeps what the extension hands to `onClose` and removes the extension's services when closed. |
| `common.service` | `ServiceRegistry` | The services of every owner, with `as(owner)` for an owner's view and `removeOwner(owner)` for its removal. |

## How an extension moves through Chassis

1. `ChassisHost.start()` reads the selection file, and `ExtensionControl` asks `ExtensionDiscovery` for every jar. Each becomes an entry: `DISABLED` when listed, `FAILED` when unreadable, undecided otherwise.
2. `ExtensionSettlement` gives the undecided and waiting entries to `DependencyResolver` together with the running ones. The resolver fails what does not fit the host, the platform or the offers, or forms a cycle; it moves to waiting what lacks a peer or a dependency, until nothing changes; it orders the rest depth first.
3. `ExtensionSettlement` starts the ordered entries one by one. Before each it checks again that every required dependency is enabled, because an earlier start in the same pass may have failed. It repeats until a pass starts nothing.
4. `ExtensionLauncher` starts it: it runs `JarTransformation` on the jar, takes the load from `SharedLoads`, which builds the `ExtensionClassLoader` from the result and runs the preparation unless another host has it open, then makes the `LoadedContext`, the host's context and the instance, then calls `enable`. Any failure closes the context, what the preparation returned and the loader before the entry becomes `FAILED`.
5. `ChassisHost.prepare()` takes the same path without starting anything: `ExtensionSettlement` orders every found extension with `DependencyResolver` and has `ExtensionLauncher` prepare each, transformation, loader and preparation as in step 4, on the loaders of its dependencies, then closes them all, dependents first. The start and the preparation share that step, so what an image prepares is what a start needs.
6. `ExtensionLauncher` stops it: it calls `disable`, closes the `LoadedContext` (resources in reverse order, then `removeOwner`), and gives the load back, whatever `disable` threw; the last host to do so closes it. `ExtensionControl` stops the enabled extensions that depend on one, directly or not, the last started first.

After an extension stops, `ExtensionEntries` keeps only its descriptor, jar path and state. That, and the registry dropping everything of the owner, is what lets a stopped extension's loader be collected; the tests check it with `LeakCheck`. The failure kept of an extension that failed to start is a copy that names the original's type and keeps its message and stack as text, because the original may be of the extension's own classes.

## Rules that keep it that way

- Contracts go into `chassis-api`, behavior into `chassis-common`. A host-specific idea, such as a kind of extension or a context method, belongs to the host, not to Chassis.
- `chassis-api` is the public surface: every public type and method has complete Javadoc, and a change to it is an `API:` change.
- Adapters and platforms depend only on `chassis-api` and keep their third-party library `compileOnly`, so the host chooses its version.
- Nothing in Chassis keeps a strong reference to an extension's classes beyond its stop. A new place that holds extension objects removes them in the stop path and gets a `LeakCheck` test.
