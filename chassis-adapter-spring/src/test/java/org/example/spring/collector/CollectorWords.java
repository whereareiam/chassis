package org.example.spring.collector;

import org.example.spring.api.Words;
import org.springframework.stereotype.Component;

/**
 * The collector extension's own bean of the type the greeting extension exports, found by scanning.
 */
@Component
public class CollectorWords implements Words {
	@Override
	public String greeting() {
		return "hello from collector";
	}
}
