/*
 * Copyright 2002-2016 the original author or authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.springframework.web.reactive.result.view.script;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import javax.script.Invocable;
import javax.script.ScriptEngine;

import static org.junit.Assert.*;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.ExpectedException;
import org.junit.rules.TemporaryFolder;
import static org.mockito.BDDMockito.*;

import org.springframework.beans.DirectFieldAccessor;
import org.springframework.context.ApplicationContextException;
import org.springframework.context.support.StaticApplicationContext;
import org.springframework.core.io.Resource;
import org.springframework.web.reactive.resource.ResourceHandlerUtils;

/**
 * Unit tests for {@link ScriptTemplateView}.
 *
 * @author Sebastien Deleuze
 */
public class ScriptTemplateViewTests {

	private ScriptTemplateView view;

	private ScriptTemplateConfigurer configurer;

	private StaticApplicationContext context;

	@Rule
	public ExpectedException expectedException = ExpectedException.none();

	@Rule
	public final TemporaryFolder tempFolder = new TemporaryFolder();


	@Before
	public void setup() {
		this.configurer = new ScriptTemplateConfigurer();
		this.context = new StaticApplicationContext();
		this.context.getBeanFactory().registerSingleton("scriptTemplateConfigurer", this.configurer);
		this.view = new ScriptTemplateView();
	}


	@Test
	public void missingTemplate() throws Exception {
		this.context.refresh();
		this.view.setResourceLoaderPath("classpath:org/springframework/web/reactive/result/view/script/");
		this.view.setUrl("missing.txt");
		this.view.setEngine(mock(InvocableScriptEngine.class));
		this.configurer.setRenderFunction("render");
		this.view.setApplicationContext(this.context);
		assertFalse(this.view.checkResourceExists(Locale.ENGLISH));
	}

	@Test
	public void missingScriptTemplateConfig() throws Exception {
		this.expectedException.expect(ApplicationContextException.class);
		this.view.setApplicationContext(new StaticApplicationContext());
		this.expectedException.expectMessage(contains("ScriptTemplateConfig"));
	}

	@Test
	public void detectScriptTemplateConfigWithEngine() {
		InvocableScriptEngine engine = mock(InvocableScriptEngine.class);
		this.configurer.setEngine(engine);
		this.configurer.setRenderObject("Template");
		this.configurer.setRenderFunction("render");
		this.configurer.setCharset(StandardCharsets.ISO_8859_1);
		this.configurer.setSharedEngine(true);

		DirectFieldAccessor accessor = new DirectFieldAccessor(this.view);
		this.view.setApplicationContext(this.context);
		assertEquals(engine, accessor.getPropertyValue("engine"));
		assertEquals("Template", accessor.getPropertyValue("renderObject"));
		assertEquals("render", accessor.getPropertyValue("renderFunction"));
		assertEquals(StandardCharsets.ISO_8859_1, accessor.getPropertyValue("defaultCharset"));
		assertEquals(true, accessor.getPropertyValue("sharedEngine"));
	}

	@Test
	public void detectScriptTemplateConfigWithEngineName() {
		this.configurer.setEngineName("nashorn");
		this.configurer.setRenderObject("Template");
		this.configurer.setRenderFunction("render");

		DirectFieldAccessor accessor = new DirectFieldAccessor(this.view);
		this.view.setApplicationContext(this.context);
		assertEquals("nashorn", accessor.getPropertyValue("engineName"));
		assertNotNull(accessor.getPropertyValue("engine"));
		assertEquals("Template", accessor.getPropertyValue("renderObject"));
		assertEquals("render", accessor.getPropertyValue("renderFunction"));
		assertEquals(StandardCharsets.UTF_8, accessor.getPropertyValue("defaultCharset"));
	}

	@Test
	public void customEngineAndRenderFunction() throws Exception {
		ScriptEngine engine = mock(InvocableScriptEngine.class);
		given(engine.get("key")).willReturn("value");
		this.view.setEngine(engine);
		this.view.setRenderFunction("render");
		this.view.setApplicationContext(this.context);
		engine = this.view.getEngine();
		assertNotNull(engine);
		assertEquals("value", engine.get("key"));
		DirectFieldAccessor accessor = new DirectFieldAccessor(this.view);
		assertNull(accessor.getPropertyValue("renderObject"));
		assertEquals("render", accessor.getPropertyValue("renderFunction"));
		assertEquals(StandardCharsets.UTF_8, accessor.getPropertyValue("defaultCharset"));
	}

	@Test
	public void nonSharedEngine() throws Exception {
		int iterations = 20;
		this.view.setEngineName("nashorn");
		this.view.setRenderFunction("render");
		this.view.setSharedEngine(false);
		this.view.setApplicationContext(this.context);
		ExecutorService executor = Executors.newFixedThreadPool(4);
		List<Future<Boolean>> results = new ArrayList<>();
		for (int i = 0; i < iterations; i++) {
			results.add(executor.submit(() -> view.getEngine() != null));
		}
		assertEquals(iterations, results.size());
		for (int i = 0; i < iterations; i++) {
			assertTrue(results.get(i).get());
		}
		executor.shutdown();
	}

	@Test
	public void nonInvocableScriptEngine() throws Exception {
		this.view.setEngine(mock(ScriptEngine.class));
		this.view.setApplicationContext(this.context);
	}

	@Test
	public void nonInvocableScriptEngineWithRenderFunction() throws Exception {
		this.view.setEngine(mock(ScriptEngine.class));
		this.view.setRenderFunction("render");
		this.expectedException.expect(IllegalArgumentException.class);
		this.view.setApplicationContext(this.context);
	}

	@Test
	public void engineAndEngineNameBothDefined() {
		this.view.setEngine(mock(InvocableScriptEngine.class));
		this.view.setEngineName("test");
		this.view.setRenderFunction("render");
		this.expectedException.expect(IllegalArgumentException.class);
		this.view.setApplicationContext(this.context);
		this.expectedException.expectMessage(contains("'engine' or 'engineName'"));
	}

	@Test
	public void engineSetterAndNonSharedEngine() {
		this.view.setEngine(mock(InvocableScriptEngine.class));
		this.view.setRenderFunction("render");
		this.view.setSharedEngine(false);
		this.expectedException.expect(IllegalArgumentException.class);
		this.view.setApplicationContext(this.context);
		this.expectedException.expectMessage(contains("sharedEngine"));
	}

	@Test
	public void resourceLoaderPath() {
		this.view.setEngine(mock(InvocableScriptEngine.class));
		this.view.setApplicationContext(this.context);
		DirectFieldAccessor viewAccessor = new DirectFieldAccessor(this.view);
		String[] resourceLoaderPaths = (String[]) viewAccessor.getPropertyValue("resourceLoaderPaths");
		assertArrayEquals(new String[] {"classpath:"}, resourceLoaderPaths);

		this.view.setResourceLoaderPath("classpath:org/springframework/web/reactive/result/view/script/");
		resourceLoaderPaths = (String[]) viewAccessor.getPropertyValue("resourceLoaderPaths");
		assertArrayEquals(new String[] {"classpath:org/springframework/web/reactive/result/view/script/"}, resourceLoaderPaths);

		this.view.setResourceLoaderPath("classpath:org/springframework/web/reactive/result/view/script");
		resourceLoaderPaths = (String[]) viewAccessor.getPropertyValue("resourceLoaderPaths");
		assertArrayEquals(new String[] {"classpath:org/springframework/web/reactive/result/view/script/"}, resourceLoaderPaths);
	}

	@Test  // CVE-2026-22737
	public void getResourceWithRelativeTraversalOutsideResourceLoaderPath() {
		prepareView("classpath:org/springframework/web/reactive/result/view/script/nashorn/");

		// Sanity check: a template inside the configured location still resolves.
		assertNotNull(this.view.getResource("template.html"));

		assertNull(this.view.getResource("../empty.txt"));
		assertNull(this.view.getResource("..\\empty.txt"));
		assertNull(this.view.getResource("./../empty.txt"));
		assertNull(this.view.getResource("nested/../../empty.txt"));
		assertNull(this.view.getResource("../../../../../../../../etc/passwd"));
	}

	@Test  // CVE-2026-22737
	public void getResourceWithAbsoluteLocationOutsideResourceLoaderPath() {
		prepareView("classpath:org/springframework/web/reactive/result/view/script/nashorn/");

		assertNull(this.view.getResource("/org/springframework/web/reactive/result/view/script/empty.txt"));
		assertNull(this.view.getResource("classpath:org/springframework/web/reactive/result/view/script/empty.txt"));
		assertNull(this.view.getResource("//org/springframework/web/reactive/result/view/script/empty.txt"));
	}

	@Test  // CVE-2026-22737
	public void getResourceWithUrlLocationOutsideResourceLoaderPath() throws Exception {
		Path tempDir = this.tempFolder.getRoot().toPath();
		Path secret = tempDir.resolve("secret.txt");
		Files.write(secret, "secret".getBytes(StandardCharsets.UTF_8));
		prepareView("classpath:org/springframework/web/reactive/result/view/script/");

		assertNull(this.view.getResource(secret.toUri().toString()));
		assertNull(this.view.getResource("file:" + secret.toUri().getPath()));
		assertNull(this.view.getResource("url:" + secret.toUri()));
	}

	@Test  // CVE-2026-22737
	public void getResourceWithEncodedTraversalOutsideResourceLoaderPath() throws Exception {
		Path tempDir = this.tempFolder.getRoot().toPath();
		Path templates = Files.createDirectories(tempDir.resolve("templates"));
		Files.write(templates.resolve("template.txt"), "template".getBytes(StandardCharsets.UTF_8));
		Files.write(tempDir.resolve("secret.txt"), "secret".getBytes(StandardCharsets.UTF_8));
		prepareView(templates.toUri().toString());

		// Sanity check: a template inside the configured location still resolves.
		assertNotNull(this.view.getResource("template.txt"));

		assertNull(this.view.getResource("../secret.txt"));
		assertNull(this.view.getResource("%2E%2E/secret.txt"));
		assertNull(this.view.getResource("%2e%2e%2Fsecret.txt"));
		assertNull(this.view.getResource("%252E%252E/secret.txt"));
		assertNull(this.view.getResource("..%2Fsecret.txt"));
	}

	@Test  // CVE-2026-22737
	public void resourceOutsideResourceLoaderPathLocationIsRejected() throws Exception {
		Path tempDir = this.tempFolder.getRoot().toPath();
		Path templates = Files.createDirectories(tempDir.resolve("templates"));
		Files.write(templates.resolve("template.txt"), "template".getBytes(StandardCharsets.UTF_8));
		Files.write(tempDir.resolve("secret.txt"), "secret".getBytes(StandardCharsets.UTF_8));

		Resource location = this.context.getResource(templates.toUri().toString());
		Resource inside = this.context.getResource(templates.toUri() + "template.txt");
		Resource outside = this.context.getResource(tempDir.resolve("secret.txt").toUri().toString());
		Resource encodedTraversal = this.context.getResource(templates.toUri() + "%2E%2E/secret.txt");

		assertTrue(ResourceHandlerUtils.isResourceUnderLocation(location, inside));
		assertFalse(ResourceHandlerUtils.isResourceUnderLocation(location, outside));
		assertFalse(ResourceHandlerUtils.isResourceUnderLocation(location, encodedTraversal));
	}

	@Test  // CVE-2026-22737
	public void getResourceWithBlankOrProtectedLocation() {
		prepareView("classpath:org/springframework/web/reactive/result/view/script/");

		assertNull(this.view.getResource(""));
		assertNull(this.view.getResource("   "));
		assertNull(this.view.getResource("../../../../META-INF/MANIFEST.MF"));
		assertNull(this.view.getResource("WEB-INF/web.xml"));
	}

	private void prepareView(String resourceLoaderPath) {
		this.context.refresh();
		this.view.setResourceLoaderPath(resourceLoaderPath);
		this.view.setEngine(mock(InvocableScriptEngine.class));
		this.view.setApplicationContext(this.context);
	}


	private interface InvocableScriptEngine extends ScriptEngine, Invocable {
	}

}
