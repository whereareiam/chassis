package org.example.spring.tooling;

import org.example.spring.peer.Tool;
import org.springframework.stereotype.Component;

/**
 * The tooling extension's bean of the peer's type, found by scanning.
 */
@Component
public class HammerTool implements Tool {
	@Override
	public String name() {
		return "hammer";
	}
}
