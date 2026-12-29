package app;

import io.opentelemetry.instrumentation.annotations.WithSpan;

public class JavaService {
  @WithSpan
  public String hello() {
    return "hello";
  }
}
