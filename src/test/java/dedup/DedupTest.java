package dedup;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import io.opentelemetry.proto.collector.trace.v1.ExportTraceServiceRequest;
import io.opentelemetry.proto.common.v1.KeyValue;
import io.opentelemetry.proto.trace.v1.Span;
import io.opentelemetry.proto.trace.v1.Status;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.zip.GZIPInputStream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Sobe a aplicação de teste com o agente, sem e com a extensão, e compara os spans. */
class DedupTest {
  private static Map<String, List<Span>> without;
  private static Map<String, List<Span>> with;

  @BeforeAll
  static void run() throws Exception {
    without = runApp(false);
    with = runApp(true);
  }

  /** Se falhar, o agente ou o Kotlin mudaram e a extensão pode não ser mais necessária. */
  @Test
  void withoutExtensionSpansAreDuplicated() {
    assertEquals(2, calls(without, "named").size());
    assertEquals(2, calls(without, "unnamed").size());
  }

  @ParameterizedTest
  @CsvSource({
    "named, custom-name",
    "unnamed, Service.unnamed",
    "noSuspension, Service.noSuspension",
    "overloaded, Service.overloaded",
    "client, Service.client",
    "detached, Service.detached",
    "failing, Service.failing",
    "failingImmediately, Service.failingImmediately",
    "cancelled, Service.cancelled",
    "internal, Service.internalFun$test_app",
    "protected, Service.protectedFun",
    "nested, Nested.nested",
    "generic, GenericService.generic",
    "beforeRetransform, RetransformTarget.target",
    "afterRetransform, RetransformTarget.target",
  })
  void oneSpanPerOpenSuspendCall(String scenario, String name) {
    assertEquals(2, calls(without, scenario).size(), describe(without, scenario));
    assertEquals(List.of(name), names(calls(with, scenario)), describe(with, scenario));
  }

  /** O span que sobra é igual ao externo de hoje: nome, kind, status, atributos, eventos e pai. */
  @ParameterizedTest
  @ValueSource(
      strings = {
        "named", "unnamed", "client", "detached", "failing", "failingImmediately", "cancelled",
        "internal", "valueClass", "nested", "protected", "generic"
      })
  void keepsTheSameData(String scenario) {
    Span before = outer(without, scenario);
    Span after = outer(with, scenario);
    assertEquals(before.getName(), after.getName());
    assertEquals(before.getKind(), after.getKind());
    assertEquals(before.getStatus(), after.getStatus());
    assertEquals(attributes(before), attributes(after));
    assertEquals(events(before), events(after));
  }

  @Test
  void spanAttributeKindAndExceptionAreRecorded() {
    assertEquals("42", attributes(outer(with, "named")).get("user.id"));
    assertEquals(Span.SpanKind.SPAN_KIND_CLIENT, outer(with, "client").getKind());
    assertEquals(
        Status.StatusCode.STATUS_CODE_ERROR, outer(with, "failing").getStatus().getCode());
  }

  @Test
  void valueClassHasOneSpan() {
    assertEquals(1, calls(with, "valueClass").size(), describe(with, "valueClass"));
    assertTrue(calls(with, "valueClass").get(0).getName().startsWith("Service.valueClass"));
  }

  @Test
  void childSpansStayUnderTheSpanAcrossDispatchers() {
    assertEquals(1, named(with, "parent", "Service.parent").size(), describe(with, "parent"));
    Span parent = named(with, "parent", "Service.parent").get(0);
    List<Span> children = named(with, "parent", "child");
    assertEquals(4, children.size(), describe(with, "parent"));
    for (Span child : children) {
      assertEquals(parent.getSpanId(), child.getParentSpanId(), describe(with, "parent"));
    }
  }

  /**
   * Retomar na thread do chamador depende do agente (PR 21086 do
   * opentelemetry-java-instrumentation). A extensão não pode mudar o resultado.
   */
  @Test
  void tailCallResumesAsWithoutExtension() {
    String before = attributes(named(without, "tailCallIo", "resumed").get(0)).get("same.thread");
    String after = attributes(named(with, "tailCallIo", "resumed").get(0)).get("same.thread");
    System.out.println("RESULT tailCallIo same.thread without=" + before + " with=" + after);
    assertEquals(before, after);
  }

  /** Só registra o que o agente faz em funções final: a extensão não as altera. */
  @Test
  void finalFunctionsAreUntouched() {
    for (var run : List.of(without, with)) {
      Span parent = named(run, "finalParent", "Final.parent").get(0);
      long under =
          named(run, "finalParent", "child").stream()
              .filter(c -> c.getParentSpanId().equals(parent.getSpanId()))
              .count();
      System.out.println("RESULT finalParent children under span=" + under + "/4");
    }
    assertEquals(names(calls(without, "finalParent")), names(calls(with, "finalParent")));
  }

  @Test
  void superCallKeepsOneSpanPerAnnotatedFunction() {
    assertEquals(
        List.of("base", "derived"), names(calls(with, "inherited")), describe(with, "inherited"));
  }

  @ParameterizedTest
  @ValueSource(strings = {"overloadedOther", "finalSuspend", "plain", "java"})
  void otherFunctionsDoNotChange(String scenario) {
    assertEquals(names(calls(without, scenario)), names(calls(with, scenario)));
  }

  /**
   * Limitação conhecida: a classe que herda um método default de interface ganha um método
   * anotado próprio, que a extensão não alcança. Caem de três para dois spans.
   */
  @Test
  void interfaceDefaultStillHasTwoSpans() {
    assertEquals(3, calls(without, "interfaceDefault").size());
    assertEquals(
        List.of("DefaultGreeter.greet", "Greeter.greet"),
        names(calls(with, "interfaceDefault")));
  }

  private static Span root(Map<String, List<Span>> run, String scenario) {
    return run.get(scenario).stream()
        .filter(s -> scenario.equals(attributes(s).get("scenario")))
        .findFirst()
        .orElseThrow();
  }

  /** Spans das chamadas do cenário: tudo menos a raiz. */
  private static List<Span> calls(Map<String, List<Span>> run, String scenario) {
    List<Span> spans = new ArrayList<>(run.getOrDefault(scenario, List.of()));
    spans.removeIf(s -> scenario.equals(attributes(s).get("scenario")));
    return spans;
  }

  private static List<Span> named(Map<String, List<Span>> run, String scenario, String name) {
    return calls(run, scenario).stream().filter(s -> s.getName().equals(name)).toList();
  }

  /** Primeiro span criado na chamada: filho direto da raiz ou início de um trace próprio. */
  private static Span outer(Map<String, List<Span>> run, String scenario) {
    Span root = root(run, scenario);
    return calls(run, scenario).stream()
        .filter(s -> s.getParentSpanId().equals(root.getSpanId()))
        .findFirst()
        .orElseThrow();
  }

  private static List<String> names(List<Span> spans) {
    return spans.stream().map(Span::getName).sorted().toList();
  }

  private static String describe(Map<String, List<Span>> run, String scenario) {
    return scenario + ": " + names(run.getOrDefault(scenario, List.of()));
  }

  /** Sem os atributos que variam por execução. */
  private static Map<String, String> attributes(Span span) {
    Map<String, String> result = new TreeMap<>();
    for (KeyValue attribute : span.getAttributesList()) {
      String key = attribute.getKey();
      if (key.startsWith("thread.")) {
        continue;
      }
      result.put(key, attribute.getValue().getStringValue());
    }
    return result;
  }

  private static List<String> events(Span span) {
    return span.getEventsList().stream()
        .map(
            e ->
                e.getName()
                    + e.getAttributesList().stream()
                        .filter(a -> !a.getKey().equals("exception.stacktrace"))
                        .map(a -> a.getKey() + "=" + a.getValue().getStringValue())
                        .sorted()
                        .collect(Collectors.joining(",", "[", "]")))
        .toList();
  }

  /** Agrupa por cenário: o trace da raiz, mais os traces abertos enquanto ela estava ativa. */
  private static Map<String, List<Span>> runApp(boolean extension) throws Exception {
    List<Span> spans = Collections.synchronizedList(new ArrayList<>());
    HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext(
        "/v1/traces",
        exchange -> {
          InputStream body = exchange.getRequestBody();
          if ("gzip".equals(exchange.getRequestHeaders().getFirst("Content-Encoding"))) {
            body = new GZIPInputStream(body);
          }
          ExportTraceServiceRequest.parseFrom(body)
              .getResourceSpansList()
              .forEach(r -> r.getScopeSpansList().forEach(s -> spans.addAll(s.getSpansList())));
          exchange.sendResponseHeaders(200, -1);
          exchange.close();
        });
    server.start();
    try {
      launch(extension, server.getAddress().getPort());
    } finally {
      server.stop(1);
    }

    Map<String, List<Span>> result = new TreeMap<>();
    List<Span> roots =
        spans.stream().filter(s -> attributes(s).containsKey("scenario")).toList();
    for (Span span : spans) {
      roots.stream()
          .filter(
              r ->
                  r.getTraceId().equals(span.getTraceId())
                      || (span.getStartTimeUnixNano() >= r.getStartTimeUnixNano()
                          && span.getEndTimeUnixNano() <= r.getEndTimeUnixNano()))
          .findFirst()
          .ifPresent(
              r ->
                  result
                      .computeIfAbsent(attributes(r).get("scenario"), k -> new ArrayList<>())
                      .add(span));
    }
    return result;
  }

  private static void launch(boolean extension, int port)
      throws IOException, InterruptedException {
    List<String> command = new ArrayList<>();
    command.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
    command.add("-javaagent:" + System.getProperty("kollapse.agent"));
    command.add("-javaagent:" + System.getProperty("kollapse.retransformAgent"));
    if (extension) {
      command.add("-Dotel.javaagent.extensions=" + System.getProperty("kollapse.extension"));
    }
    command.add("-Dotel.instrumentation.kotlinx-coroutines-annotations.enabled=true");
    command.add("-Dotel.exporter.otlp.protocol=http/protobuf");
    command.add("-Dotel.exporter.otlp.endpoint=http://127.0.0.1:" + port);
    command.add("-Dotel.metrics.exporter=none");
    command.add("-Dotel.logs.exporter=none");
    command.add("-cp");
    command.add(System.getProperty("kollapse.appClasspath"));
    command.add("app.MainKt");
    command.add("retransform");

    Path log = Files.createTempFile("kollapse-app", ".log");
    Process process =
        new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(log.toFile()).start();
    boolean finished = process.waitFor(2, TimeUnit.MINUTES);
    if (!finished) {
      process.destroyForcibly();
    }
    assertTrue(finished && process.exitValue() == 0, Files.readString(log));
    Files.delete(log);
  }
}
