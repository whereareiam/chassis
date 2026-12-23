---
title: Spring
description: Make extensions through Spring, each with a child context of the host's that holds its own beans and what its dependencies export.
---

`chassis-adapter-spring` makes each extension through a Spring context of its own, a child of the host's context. The extension's main class is that context's configuration: Spring makes it, injects it, and scans or imports whatever its annotations say.

## Dependencies

The adapter does not bring Spring; the host ships its own Spring Framework 7:

```kotlin
dependencies {
    implementation("me.whereareiam.chassis:chassis-common:0.1.0")
    implementation("me.whereareiam.chassis:chassis-adapter-spring:0.1.0")
    implementation("org.springframework:spring-context:7.1.1")
}
```

Add `org.springframework` to the [export layer](../class-loading/index.md#the-export-layer) and keep it unrelocated: extensions use Spring's annotations, and the classes Spring generates for a configuration live in the extension's loader and refer to Spring's.

## Setting up the factory

Pass a `SpringExtensionFactory` with the host's context to `ChassisHost` in place of `ExtensionFactory.CONSTRUCTOR`:

```java
import me.whereareiam.chassis.adapter.spring.SpringExtensionFactory;
import me.whereareiam.chassis.common.ChassisHost;

ChassisHost<ModuleContext, Void> modules = new ChassisHost<>(options, ExampleModule.class,
        base -> new HostModuleContext(base, scheduler), new SpringExtensionFactory(hostContext));
```

## The extension

The main class must be a Spring `@Configuration`. A host usually gives its extensions an annotation of its own that carries it, so an extension writes one word:

```java
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Configuration
@ComponentScan
public @interface Module {
}
```

```java
@Module
public class GreetingModule implements ExampleModule {
    private final Words words;

    public GreetingModule(Words words) {
        this.words = words;
    }

    @Override
    public void enable(@NotNull ModuleContext context) {
        context.logger().log(System.Logger.Level.INFO, words.greeting());
    }
}
```

`@ComponentScan` without packages scans the main class's package and its subpackages, in the extension's own jar only. A main class that is no `@Configuration`, directly or through such an annotation, makes the extension fail to start with `The main class <class> of '<id>' is no Spring @Configuration`.

## What an extension's context offers

| Bean | Value |
| --- | --- |
| its context, as `ExtensionContext` and as the host's own context type | the context of this load |
| `Services` | the services as this extension, so what it registers is removed when it stops |
| `ExtensionDescriptor` | the extension's descriptor |
| `ExtensionBeans` | the extension's [own beans](#an-extensions-own-beans) |
| the beans of each enabled dependency whose type, a superclass or an interface lies in a package that dependency [exports](../descriptor/index.md#fields) | the dependency's own instances |
| every bean of the host's context, through the parent | usable when the extension sees its type through the export layer |

A dependency's other beans stay out of the dependent's context, so a dependent injects a dependency's exported interface and never its implementation:

```yaml
id: greeting
version: 1.0.0
main: org.example.greeting.GreetingModule
exports: [org.example.greeting.api]
```

```java
@Module
public class UserModule implements ExampleModule {
    public UserModule(Words words) {   // org.example.greeting.api.Words, made in greeting's context
        ...
    }
}
```

## An extension's own beans

Spring injects only beans of the context itself, so the adapter registers a dependency's exported beans in the dependent's context, as the same objects. `getBeansOfType` of a dependent's context therefore returns them beside the dependent's own. A host that gathers what each extension offers, such as the listeners or commands of a type, asks the extension's `ExtensionBeans` instead: it returns the beans of the type in the order `getBeansOfType` does, without those the adapter put there (the dependencies' beans, the context, `Services`, the descriptor and itself).

```java
import me.whereareiam.chassis.adapter.spring.ExtensionBeans;

ExtensionBeans beans = extensionContext.getBean(ExtensionBeans.class);
for (Words words : beans.ofType(Words.class).values())   // the extension's own Words, never greeting's
    registry.add(words);
```

An extension can inject `ExtensionBeans` too. A dependency's `ExtensionBeans` never reaches its dependents.

## When an extension stops

Its context closes when the extension stops or fails to start: Spring destroys its beans, and the adapter clears what Spring cached about the extension's classes. That includes the lookups by type the host's context and its parents remember, so Spring looks up their beans anew after an extension stopped. A dependency stops only after its dependents, so a dependent's copies of its beans are gone first. The adapter's own test starts a dependency and a dependent, stops them, and checks with [`LeakCheck`](../testing/index.md#checking-that-a-stopped-extension-is-collected) that both class loaders are collected.
