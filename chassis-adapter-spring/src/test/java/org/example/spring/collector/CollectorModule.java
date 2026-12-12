package org.example.spring.collector;

import me.whereareiam.chassis.ExtensionContext;
import me.whereareiam.chassis.adapter.spring.ExtensionBeans;
import me.whereareiam.chassis.adapter.spring.SpringModule;
import org.example.spring.api.Words;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * A dependent of the greeting extension with a bean of its own of the type greeting exports.
 */
@Configuration
public class CollectorModule implements SpringModule {
	private final ApplicationContext context;
	private final ExtensionBeans beans;

	public CollectorModule(ApplicationContext context, ExtensionBeans beans) {
		this.context = context;
		this.beans = beans;
	}

	@Bean
	public Words collectorWords() {
		return () -> "hello from collector";
	}

	@Override
	public void enable(ExtensionContext extension) {
		String all = String.join(",", context.getBeansOfType(Words.class).keySet());
		String own = String.join(",", beans.ofType(Words.class).keySet());
		System.setProperty("chassis.test.spring.collector", all + " | " + own);
	}
}
