/*
 * Copyright 2002-2018 the original author or authors.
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

package org.springframework.web.reactive.function.server;

import java.io.File;
import java.io.IOException;
import java.net.MalformedURLException;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.core.io.UrlResource;
import org.springframework.util.StringUtils;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * @author Arjen Poutsma
 */
public class PathResourceLookupFunctionTests {

	@Rule
	public final TemporaryFolder tempFolder = new TemporaryFolder();

	@Test
	public void normal() throws Exception {
		ClassPathResource location = new ClassPathResource("org/springframework/web/reactive/function/server/");

		PathResourceLookupFunction
				function = new PathResourceLookupFunction("/resources/**", location);
		MockServerRequest request = MockServerRequest.builder()
				.uri(new URI("http://localhost/resources/response.txt"))
				.build();
		Mono<Resource> result = function.apply(request);

		File expected = new ClassPathResource("response.txt", getClass()).getFile();
		StepVerifier.create(result)
				.expectNextMatches(resource -> {
					try {
						return expected.equals(resource.getFile());
					}
					catch (IOException ex) {
						return false;
					}
				})
				.expectComplete()
				.verify();
	}

	@Test
	public void subPath() throws Exception {
		ClassPathResource location = new ClassPathResource("org/springframework/web/reactive/function/server/");

		PathResourceLookupFunction function = new PathResourceLookupFunction("/resources/**", location);
		MockServerRequest request = MockServerRequest.builder()
				.uri(new URI("http://localhost/resources/child/response.txt"))
				.build();
		Mono<Resource> result = function.apply(request);
		String path = "org/springframework/web/reactive/function/server/child/response.txt";
		File expected = new ClassPathResource(path).getFile();
		StepVerifier.create(result)
				.expectNextMatches(resource -> {
					try {
						return expected.equals(resource.getFile());
					}
					catch (IOException ex) {
						return false;
					}
				})
				.expectComplete()
				.verify();
	}

	@Test
	public void notFound() throws Exception {
		ClassPathResource location = new ClassPathResource("org/springframework/web/reactive/function/server/");

		PathResourceLookupFunction function = new PathResourceLookupFunction("/resources/**", location);
		MockServerRequest request = MockServerRequest.builder()
				.uri(new URI("http://localhost/resources/foo"))
				.build();
		Mono<Resource> result = function.apply(request);
		StepVerifier.create(result)
				.expectComplete()
				.verify();
	}

	@Test  // CVE-2024-38819
	public void rejectsEncodedPathTraversal() throws Exception {
		Path temporaryFolder = this.tempFolder.getRoot().toPath();
		Files.write(temporaryFolder.resolve("secret.txt"), "secret".getBytes(StandardCharsets.UTF_8));
		Path locationFolder = Files.createDirectory(temporaryFolder.resolve("public"));
		Files.write(locationFolder.resolve("response.txt"), "public".getBytes(StandardCharsets.UTF_8));

		PathResourceLookupFunction function = new PathResourceLookupFunction("/resources/**",
				new FileSystemResource(locationFolder.toString() + "/"));

		// A legitimate resource under the location is still served
		StepVerifier.create(function.apply(request("/resources/response.txt")))
				.expectNextCount(1)
				.expectComplete()
				.verify();

		// Encoded "//../": StringUtils#cleanPath cancels the ".." against the empty
		// path segment, while the file system does not, escaping the location
		expectEmpty(function, "/resources/%2F%2F..%2Fsecret.txt");
		expectEmpty(function, "/resources/%2F%2F%2E%2E%2Fsecret.txt");
		expectEmpty(function, "/resources/%252F%252F%252E%252E%252Fsecret.txt");

		// Encoded and double encoded "../"
		expectEmpty(function, "/resources/%2E%2E%2Fsecret.txt");
		expectEmpty(function, "/resources/%252E%252E%252Fsecret.txt");
		expectEmpty(function, "/resources/%2E%2E%2F%2E%2E%2Fsecret.txt");
	}

	@Test  // CVE-2024-38819
	public void rejectsEncodedBackslashPathTraversal() throws Exception {
		ClassPathResource location = new ClassPathResource("org/springframework/web/reactive/function/server/");
		PathResourceLookupFunction function = new PathResourceLookupFunction("/resources/**", location);

		// Encoded "\\..\": StringUtils#cleanPath cancels the ".." against the empty
		// path segment, while a file system with "\" as separator does not
		expectEmpty(function, "/resources/%5C%5C..%5Cresponse.txt");
		expectEmpty(function, "/resources/%5C%5C%2E%2E%5Cresponse.txt");
	}

	@Test  // CVE-2026-41843
	public void rejectsProtectedDirectoryRegardlessOfCase() throws Exception {
		Path temporaryFolder = this.tempFolder.getRoot().toPath();
		Path locationFolder = Files.createDirectory(temporaryFolder.resolve("public"));
		Files.write(locationFolder.resolve("response.txt"), "public".getBytes(StandardCharsets.UTF_8));
		Path webInf = Files.createDirectory(locationFolder.resolve("web-inf"));
		Files.write(webInf.resolve("web.xml"), "secret".getBytes(StandardCharsets.UTF_8));
		Path metaInf = Files.createDirectory(locationFolder.resolve("meta-inf"));
		Files.write(metaInf.resolve("MANIFEST.MF"), "secret".getBytes(StandardCharsets.UTF_8));

		PathResourceLookupFunction function = new PathResourceLookupFunction("/resources/**",
				new FileSystemResource(locationFolder.toString() + "/"));

		// A legitimate resource under the location is still served
		StepVerifier.create(function.apply(request("/resources/response.txt")))
				.expectNextCount(1)
				.expectComplete()
				.verify();

		// Lower/mixed case variants of the protected directories must be rejected
		expectEmpty(function, "/resources/web-inf/web.xml");
		expectEmpty(function, "/resources/Web-Inf/web.xml");
		expectEmpty(function, "/resources/meta-inf/MANIFEST.MF");
		expectEmpty(function, "/resources/Meta-Inf/MANIFEST.MF");

		// ... including encoded variants
		expectEmpty(function, "/resources/%77eb-inf/web.xml");
		expectEmpty(function, "/resources/%6Deta-inf/MANIFEST.MF");
	}

	@Test  // CVE-2024-38816
	public void rejectsBackslashPathTraversal() throws Exception {
		Path temporaryFolder = this.tempFolder.getRoot().toPath();
		Files.write(temporaryFolder.resolve("secret.txt"), "secret".getBytes(StandardCharsets.UTF_8));
		Path locationFolder = Files.createDirectory(temporaryFolder.resolve("public"));
		Files.write(locationFolder.resolve("response.txt"), "public".getBytes(StandardCharsets.UTF_8));

		Resource location = new BackslashSeparatorFileSystemResource(locationFolder.toString() + "/");

		// "\\..\": StringUtils#cleanPath cancels the ".." against the empty path
		// segment, while the file system does not, escaping the location
		assertTrue(location.createRelative("\\\\..\\secret.txt").exists());

		PathResourceLookupFunction function = new PathResourceLookupFunction("/resources/**", location);

		// A legitimate resource under the location is still served
		StepVerifier.create(function.apply(request("/resources/response.txt")))
				.expectNextCount(1)
				.expectComplete()
				.verify();

		// Encoded backslash traversal
		expectEmpty(function, "/resources/%5C%5C..%5Csecret.txt");
		expectEmpty(function, "/resources/%5C%5C%2E%2E%5Csecret.txt");
		expectEmpty(function, "/resources/%2F%5C..%5Csecret.txt");
	}

	@Test  // CVE-2024-38816
	public void rejectsDoubleDecodedBackslashPathTraversalWithUrlResource() throws Exception {
		Path temporaryFolder = this.tempFolder.getRoot().toPath();
		Files.write(temporaryFolder.resolve("secret.txt"), "secret".getBytes(StandardCharsets.UTF_8));
		Path locationFolder = Files.createDirectory(temporaryFolder.resolve("public"));
		Files.write(locationFolder.resolve("response.txt"), "public".getBytes(StandardCharsets.UTF_8));

		Resource location = new BackslashSeparatorUrlResource(locationFolder.toUri().toURL());

		// A "file:" URL is decoded once more when resolved against the file system,
		// so an encoded "..\" in the relative URL escapes the location
		assertTrue(location.createRelative("%2E%2E%5Csecret.txt").exists());

		PathResourceLookupFunction function = new PathResourceLookupFunction("/resources/**", location);

		// A legitimate resource under the location is still served
		StepVerifier.create(function.apply(request("/resources/response.txt")))
				.expectNextCount(1)
				.expectComplete()
				.verify();

		// Double encoded backslash traversal must not be decoded for a UrlResource location
		expectEmpty(function, "/resources/%252E%252E%255Csecret.txt");
		expectEmpty(function, "/resources/..%255Csecret.txt");
	}

	@Test  // CVE-2026-22745
	public void lookupChecksExistsFirst() {
		AtomicBoolean existsCalled = new AtomicBoolean();
		AtomicBoolean canReadCalled = new AtomicBoolean();
		File file = new File("/dev/my.txt") {
			@Override
			public boolean exists() {
				existsCalled.set(true);
				return false;
			}
			@Override
			public boolean canRead() {
				canReadCalled.set(true);
				return false;
			}
		};
		PathResourceLookupFunction function = new PathResourceLookupFunction("/resources/**", createLocation(file));

		StepVerifier.create(function.apply(request("/resources/my.txt")))
				.expectComplete()
				.verify();
		assertTrue(existsCalled.get());
		assertFalse(canReadCalled.get());
	}

	@Test  // CVE-2026-22745
	public void lookupChecksCanReadAfterExists() {
		AtomicBoolean existsCalled = new AtomicBoolean();
		AtomicBoolean canReadCalled = new AtomicBoolean();
		File file = new File("/dev/my.txt") {
			@Override
			public boolean exists() {
				existsCalled.set(true);
				return true;
			}
			@Override
			public boolean canRead() {
				canReadCalled.set(true);
				return false;
			}
		};
		PathResourceLookupFunction function = new PathResourceLookupFunction("/resources/**", createLocation(file));

		StepVerifier.create(function.apply(request("/resources/my.txt")))
				.expectComplete()
				.verify();
		assertTrue(existsCalled.get());
		assertTrue(canReadCalled.get());
	}

	private Resource createLocation(File relativeFile) {
		return new FileSystemResource("/dev/") {
			@Override
			public Resource createRelative(String relativePath) {
				return new FileSystemResource(relativeFile);
			}
		};
	}

	private void expectEmpty(PathResourceLookupFunction function, String requestUri) {
		StepVerifier.create(function.apply(request(requestUri)))
				.expectComplete()
				.verify();
	}

	private ServerRequest request(String requestUri) {
		// Use the URI variant to keep the raw, encoded request path as-is
		return MockServerRequest.builder()
				.uri(URI.create("https://localhost" + requestUri))
				.build();
	}

	@Test
	public void composeResourceLookupFunction() throws Exception {
		ClassPathResource defaultResource = new ClassPathResource("response.txt", getClass());

		Function<ServerRequest, Mono<Resource>> lookupFunction =
				new PathResourceLookupFunction("/resources/**",
						new ClassPathResource("org/springframework/web/reactive/function/server/"));

		Function<ServerRequest, Mono<Resource>> customLookupFunction =
				lookupFunction.andThen(resourceMono -> resourceMono
								.switchIfEmpty(Mono.just(defaultResource)));

		MockServerRequest request = MockServerRequest.builder()
				.uri(new URI("http://localhost/resources/foo"))
				.build();

		Mono<Resource> result = customLookupFunction.apply(request);
		StepVerifier.create(result)
				.expectNextMatches(resource -> {
					try {
						return defaultResource.getFile().equals(resource.getFile());
					}
					catch (IOException ex) {
						return false;
					}
				})
				.expectComplete()
				.verify();
	}


	/**
	 * {@link FileSystemResource} that resolves backslashes in relative paths as
	 * folder separators, as file systems on MS Windows do.
	 */
	private static class BackslashSeparatorFileSystemResource extends FileSystemResource {

		BackslashSeparatorFileSystemResource(String path) {
			super(path);
		}

		@Override
		public Resource createRelative(String relativePath) {
			String pathToUse = StringUtils.replace(relativePath, "\\", "/");
			return new BackslashSeparatorFileSystemResource(StringUtils.applyRelativePath(getPath(), pathToUse));
		}
	}


	/**
	 * {@link UrlResource} for "file:" URLs that resolves backslashes in the decoded
	 * URL path as folder separators, as file systems on MS Windows do.
	 */
	private static class BackslashSeparatorUrlResource extends UrlResource {

		BackslashSeparatorUrlResource(URL url) {
			super(url);
		}

		@Override
		public Resource createRelative(String relativePath) throws MalformedURLException {
			if (relativePath.startsWith("/")) {
				relativePath = relativePath.substring(1);
			}
			return new BackslashSeparatorUrlResource(new URL(getURL(), relativePath));
		}

		@Override
		public File getFile() {
			String path = StringUtils.uriDecode(getURL().getPath(), StandardCharsets.UTF_8);
			return new File(StringUtils.replace(path, "\\", "/"));
		}
	}

}
