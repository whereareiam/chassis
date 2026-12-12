package me.whereareiam.chassis.common.loading;

import me.whereareiam.chassis.Extension;
import me.whereareiam.chassis.common.ChassisHost;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ExportLayerTest {
	private final ClassLoader host = getClass().getClassLoader();

	@Test
	void exportsAPackageWithItsSubpackages() {
		ExportLayer layer = new ExportLayer(host, List.of("me.whereareiam.chassis"));

		assertTrue(layer.exports("me.whereareiam.chassis.Extension"));
		assertTrue(layer.exports("me.whereareiam.chassis.common.ChassisHost"));
		assertTrue(layer.exports("me/whereareiam/chassis/model/ExtensionDescriptor.class"));
		assertFalse(layer.exports("me.whereareiam.chassisx.Other"));
		assertFalse(layer.exports("org.example.Other"));
	}

	@Test
	void hidesAPackageWithItsSubpackagesBelowAnExportedOne() {
		ExportLayer layer = new ExportLayer(host, List.of("me.whereareiam.chassis"), List.of("me.whereareiam.chassis.common"));

		assertTrue(layer.exports("me.whereareiam.chassis.Extension"));
		assertFalse(layer.exports("me.whereareiam.chassis.common.ChassisHost"));
		assertFalse(layer.exports("me.whereareiam.chassis.common.loading.ExportLayer"));
		assertFalse(layer.exports("me/whereareiam/chassis/common/loading/ExportLayer.class"));
		assertTrue(layer.exports("me.whereareiam.chassis.commonplace.Shared"));
		assertEquals(List.of("me.whereareiam.chassis.common"), layer.hidden());
	}

	@Test
	void loadsAnExportedClassFromTheHostAndNoHiddenOne() throws Exception {
		ExportLayer layer = new ExportLayer(host, List.of("me.whereareiam.chassis"), List.of("me.whereareiam.chassis.common"));

		assertSame(Extension.class, layer.loadClass(Extension.class.getName()));
		assertThrows(ClassNotFoundException.class, () -> layer.loadClass(ChassisHost.class.getName()));
		assertEquals(null, layer.getResource(ChassisHost.class.getName().replace('.', '/') + ".class"));
		assertFalse(layer.getResources(ChassisHost.class.getName().replace('.', '/') + ".class").hasMoreElements());
	}
}
