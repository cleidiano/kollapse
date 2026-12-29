package app;

import java.lang.instrument.Instrumentation;

public final class RetransformAgent {
  private static volatile Instrumentation instrumentation;

  public static void premain(String args, Instrumentation inst) {
    instrumentation = inst;
  }

  public static void retransform(Class<?> type) throws Exception {
    instrumentation.retransformClasses(type);
  }
}
