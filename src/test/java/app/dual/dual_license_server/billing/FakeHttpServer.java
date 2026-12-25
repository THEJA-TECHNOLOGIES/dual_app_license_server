package app.dual.dual_license_server.billing;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.locks.LockSupport;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A payment provider's API on a random local port: records every request, answers with
 * {@link #answer}, and on demand fails with a status, closes the connection without answering, or stays silent.
 */
public abstract class FakeHttpServer {

	static final JsonMapper JSON = JsonMapper.builder().build();

	/** One recorded request; {@code path} has no query. */
	public record Request(String method, String path, String query, String body, String authorization) {

		public JsonNode json() {
			return JSON.readTree(this.body);
		}

	}

	record Reply(int status, Object body) {
	}

	/** A failure for matching requests; status 0 closes the connection without an answer, {@link #SILENT} first waits. */
	private record Failure(String method, String pathPart, int status, String description) {
	}

	private static final int SILENT = -1;

	private final HttpServer server;

	private final List<Request> requests = new CopyOnWriteArrayList<>();

	private final List<Failure> failures = new CopyOnWriteArrayList<>();

	FakeHttpServer() {
		try {
			this.server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
		this.server.setExecutor(Executors.newCachedThreadPool(Thread.ofPlatform().daemon().factory()));
		this.server.createContext("/", this::handle);
		this.server.start();
	}

	abstract Reply answer(Request request);

	public String baseUrl() {
		return "http://" + this.server.getAddress().getAddress().getHostAddress() + ":" + this.server.getAddress().getPort();
	}

	/** Forgets recorded requests and failures (call before each test). */
	public void reset() {
		this.requests.clear();
		this.failures.clear();
	}

	/** Requests with {@code method} whose path contains {@code pathPart} answer {@code status}. */
	public void fail(String method, String pathPart, int status, String description) {
		this.failures.add(new Failure(method, pathPart, status, description));
	}

	/** Matching requests get no answer: the connection is closed. */
	public void dropConnection(String method, String pathPart) {
		fail(method, pathPart, 0, "");
	}

	/** Matching requests get no answer for five seconds, with the connection open. */
	public void staySilent(String method, String pathPart) {
		fail(method, pathPart, SILENT, "");
	}

	public void recover() {
		this.failures.clear();
	}

	public List<Request> requests() {
		return List.copyOf(this.requests);
	}

	public List<Request> requests(String method, String pathPart) {
		return this.requests.stream().filter(r -> r.method().equals(method) && r.path().contains(pathPart)).toList();
	}

	private void handle(HttpExchange exchange) throws IOException {
		try (exchange) {
			Request request = new Request(exchange.getRequestMethod(), exchange.getRequestURI().getPath(),
					exchange.getRequestURI().getQuery(), new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8),
					exchange.getRequestHeaders().getFirst("Authorization"));
			this.requests.add(request);
			Reply reply = this.failures.stream()
				.filter(f -> f.method().equals(request.method()) && request.path().contains(f.pathPart()))
				.findFirst()
				.map(f -> new Reply(f.status(), Map.of("error", Map.of("description", f.description()))))
				.orElseGet(() -> answer(request));
			if (reply.status() == SILENT) {
				LockSupport.parkNanos(Duration.ofSeconds(5).toNanos());
				return;
			}
			if (reply.status() == 0) {
				return;
			}
			byte[] body = JSON.writeValueAsBytes(reply.body());
			exchange.getResponseHeaders().add("Content-Type", "application/json");
			exchange.sendResponseHeaders(reply.status(), body.length);
			exchange.getResponseBody().write(body);
		}
	}

}
