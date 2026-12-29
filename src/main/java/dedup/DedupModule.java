package dedup;

import static net.bytebuddy.matcher.ElementMatchers.declaresMethod;
import static net.bytebuddy.matcher.ElementMatchers.isAnnotatedWith;
import static net.bytebuddy.matcher.ElementMatchers.nameEndsWith;

import io.opentelemetry.javaagent.extension.instrumentation.InstrumentationModule;
import io.opentelemetry.javaagent.extension.instrumentation.TypeInstrumentation;
import io.opentelemetry.javaagent.extension.instrumentation.TypeTransformer;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.bytebuddy.asm.AsmVisitorWrapper;
import net.bytebuddy.description.annotation.AnnotationDescription;
import net.bytebuddy.description.field.FieldDescription;
import net.bytebuddy.description.field.FieldList;
import net.bytebuddy.description.method.MethodDescription;
import net.bytebuddy.description.method.MethodList;
import net.bytebuddy.description.type.TypeDescription;
import net.bytebuddy.implementation.Implementation;
import net.bytebuddy.matcher.ElementMatcher;
import net.bytebuddy.pool.TypePool;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * Uma open suspend fun vira dois métodos anotados: o delegador e o nome$suspendImpl. Remove
 * o @WithSpan do $suspendImpl e mantém o do delegador: como o delegador não tem máquina de
 * estados, é nele que o agente põe o span no contexto da corrotina, o que mantém os spans filhos
 * no lugar após troca de dispatcher.
 */
public class DedupModule extends InstrumentationModule {
  private static final String SUFFIX = "$suspendImpl";
  private static final String WITH_SPAN = "instrumentation.annotations.WithSpan";

  public DedupModule() {
    super("suspendimpl-dedup");
  }

  /** A anotação precisa sair antes de o agente a ler; só o último lugar da fila funciona. */
  @Override
  public int order() {
    return Integer.MAX_VALUE;
  }

  @Override
  public List<TypeInstrumentation> typeInstrumentations() {
    return Collections.singletonList(new Dedup());
  }

  static class Dedup implements TypeInstrumentation {
    @Override
    public ElementMatcher<TypeDescription> typeMatcher() {
      return declaresMethod(
          nameEndsWith(SUFFIX).and(isAnnotatedWith(nameEndsWith(WITH_SPAN))));
    }

    @Override
    public void transform(TypeTransformer transformer) {
      transformer.applyTransformer(
          (builder, type, classLoader, module, domain) -> builder.visit(new Wrapper()));
    }
  }

  static class Wrapper implements AsmVisitorWrapper {
    @Override
    public int mergeWriter(int flags) {
      return flags;
    }

    @Override
    public int mergeReader(int flags) {
      return flags;
    }

    @Override
    public ClassVisitor wrap(
        TypeDescription type,
        ClassVisitor visitor,
        Implementation.Context context,
        TypePool pool,
        FieldList<FieldDescription.InDefinedShape> fields,
        MethodList<?> methods,
        int writerFlags,
        int readerFlags) {
      Set<String> redundant = redundantImpls(type.getInternalName(), methods);

      return new ClassVisitor(Opcodes.ASM9, visitor) {
        @Override
        public MethodVisitor visitMethod(
            int access, String name, String descriptor, String signature, String[] exceptions) {
          MethodVisitor next =
              super.visitMethod(access, name, descriptor, signature, exceptions);
          if (!redundant.contains(name + descriptor)) {
            return next;
          }
          return new MethodVisitor(Opcodes.ASM9, next) {
            @Override
            public AnnotationVisitor visitAnnotation(String annotation, boolean visible) {
              if (annotation.endsWith("/instrumentation/annotations/WithSpan;")) {
                return null;
              }
              return super.visitAnnotation(annotation, visible);
            }
          };
        }
      };
    }

    /**
     * Os $suspendImpl (nome + descritor) cujo delegador também está anotado. Sem um delegador
     * anotado o impl fica como está, porque tirar a anotação dele perderia o span.
     */
    private static Set<String> redundantImpls(String owner, MethodList<?> methods) {
      Set<String> delegators = new HashSet<>();
      for (MethodDescription method : methods) {
        if (!method.isStatic() && !method.isBridge() && hasWithSpan(method)) {
          // Funções internal: o delegador é "nome$modulo", mas o impl é "nome$suspendImpl".
          String name = method.getInternalName();
          int module = name.indexOf('$');
          delegators.add((module > 0 ? name.substring(0, module) : name) + method.getDescriptor());
        }
      }

      Set<String> result = new HashSet<>();
      String receiver = "(L" + owner + ";";
      for (MethodDescription method : methods) {
        String name = method.getInternalName();
        String descriptor = method.getDescriptor();
        if (name.endsWith(SUFFIX)
            && descriptor.startsWith(receiver)
            && delegators.contains(
                name.substring(0, name.length() - SUFFIX.length())
                    + "("
                    + descriptor.substring(receiver.length()))) {
          result.add(name + descriptor);
        }
      }
      return result;
    }

    private static boolean hasWithSpan(MethodDescription method) {
      for (AnnotationDescription annotation : method.getDeclaredAnnotations()) {
        if (annotation.getAnnotationType().getName().endsWith(WITH_SPAN)) {
          return true;
        }
      }
      return false;
    }
  }
}
