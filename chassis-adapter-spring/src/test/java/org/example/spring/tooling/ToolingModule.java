package org.example.spring.tooling;

import me.whereareiam.chassis.ExtensionContext;
import me.whereareiam.chassis.adapter.spring.HostPlugin;
import me.whereareiam.chassis.adapter.spring.SpringModule;
import org.example.spring.peer.Tool;

/**
 * An extension that scans a bean of its own implementing the API of a peer it names.
 */
@HostPlugin
public class ToolingModule implements SpringModule {
	private final Tool tool;

	public ToolingModule(Tool tool) {
		this.tool = tool;
	}

	@Override
	public void enable(ExtensionContext context) {
		System.setProperty("chassis.test.spring.tooling", tool.name() + " from " + Tool.class.getClassLoader().getName());
	}
}
