package me.whereareiam.chassis.adapter.spring;

import org.jetbrains.annotations.NotNull;
import org.springframework.beans.factory.ListableBeanFactory;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * An extension's own beans: those of its Spring context that {@link SpringExtensionFactory} did not put there. Every
 * extension's context holds one, so a host that has the context of an extension, or the extension itself, asks it for
 * the beans the extension made, without the beans of exported types its dependencies hand it and without its
 * {@code ExtensionContext}, {@code ExtensionDescriptor}, {@code Services} and this object.
 *
 * <pre>{@code
 * ExtensionBeans beans = extensionContext.getBean(ExtensionBeans.class);
 * for (Words words : beans.ofType(Words.class).values()) registry.add(words);
 * }</pre>
 *
 * <p>{@link ListableBeanFactory#getBeansOfType(Class)} of the extension's context answers the same question with the
 * beans its dependencies handed it included, because Spring offers those for injection only as beans of the
 * dependent's own context.</p>
 */
public final class ExtensionBeans {
	private final @NotNull ListableBeanFactory beans;
	private final @NotNull Set<String> registered;

	ExtensionBeans(@NotNull ListableBeanFactory beans, @NotNull Set<String> registered) {
		this.beans = beans;
		this.registered = Set.copyOf(registered);
	}

	/**
	 * Returns the extension's own beans of a type: those {@link ListableBeanFactory#getBeansOfType(Class)} of its context
	 * returns, in the same order, without the beans the factory put there.
	 *
	 * @param type the type, a superclass or an interface of the beans
	 * @param <T>  the beans' type
	 * @return the beans by name; empty when the extension made none of the type
	 */
	public <T> @NotNull Map<String, T> ofType(@NotNull Class<T> type) {
		Map<String, T> own = new LinkedHashMap<>(beans.getBeansOfType(type));
		own.keySet().removeAll(registered);

		return Collections.unmodifiableMap(own);
	}
}
