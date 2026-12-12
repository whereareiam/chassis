package org.example.dependent;

import me.whereareiam.chassis.ExtensionContext;
import me.whereareiam.chassis.common.Greeting;
import me.whereareiam.chassis.common.TestModule;
import me.whereareiam.chassis.service.ServiceKey;
import org.example.greeting.Shared;

import java.net.URL;

public final class DependentModule implements TestModule {
	@Override
	public void enable(ExtensionContext context) {
		String greeting = context.services().find(ServiceKey.of(Greeting.class)).orElseThrow().text();
		if (!greeting.startsWith(Shared.GREETING)) throw new IllegalStateException("Unexpected greeting " + greeting);

		System.setProperty("chassis.test.dependent.saw", greeting);
		System.setProperty("chassis.test.dependent.junit", String.valueOf(visible("org.junit.jupiter.api.Test")));
		System.setProperty("chassis.test.dependent.shared", String.valueOf(visible("org.example.greeting.Shared")));
		System.setProperty("chassis.test.dependent.secret", String.valueOf(visible("org.example.secret.Secret")));
		System.setProperty("chassis.test.dependent.library", String.valueOf(visible("org.example.library.LibraryText")));
		System.setProperty("chassis.test.dependent.sharedFrom", loaderOf("org.example.greeting.Shared"));
		System.setProperty("chassis.test.dependent.sharedResource", resource("org/example/greeting/Shared.class"));
		System.setProperty("chassis.test.dependent.secretResource", resource("org/example/secret/Secret.class"));
	}

	private String loaderOf(String name) {
		try {
			return Class.forName(name, false, getClass().getClassLoader()).getClassLoader().getName();
		} catch (ClassNotFoundException e) {
			return "none";
		}
	}

	private String resource(String name) {
		URL found = getClass().getClassLoader().getResource(name);

		return found == null ? "none" : found.toString();
	}

	private boolean visible(String name) {
		try {
			Class.forName(name, false, getClass().getClassLoader());
			return true;
		} catch (ClassNotFoundException e) {
			return false;
		}
	}
}
