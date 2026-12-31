# Kollapse

Uma experimentação com extensão do agente OpenTelemetry Java que deixa **um span por chamada** de `open suspend fun`
anotada com `@WithSpan`, sem mudar o agente nem a aplicação.

## Uso

```bash
./gradlew build   # gera build/libs/kollapse-0.1.0.jar

java -javaagent:opentelemetry-javaagent.jar \
     -Dotel.javaagent.extensions=kollapse-0.1.0.jar \
     -Dotel.instrumentation.kotlinx-coroutines-annotations.enabled=true \
     -jar app.jar
```

Para desligar: `-Dotel.instrumentation.suspendimpl-dedup.enabled=false`.

## Como funciona

O Kotlin emite o método público (delegador) e o `nome$suspendImpl` estático, que tem o corpo, e
copia a anotação para os dois. A extensão remove o `@WithSpan` do `$suspendImpl` no carregamento
da classe. Ela não cria spans.

O delegador é o que fica porque não tem máquina de estados: só nesse caso o agente põe o span no
contexto da corrotina. Mantendo o `$suspendImpl`, os spans criados dentro de um `withContext` de
outro dispatcher sairiam de baixo do span.

O span que sobra é o mesmo span externo de hoje: nome, `kind`, atributos, status, eventos e pai.

## Limitações

- **Ordem de transformação:** depende de `order() = Integer.MAX_VALUE`, comportamento interno do
  agente. O CI roda toda semana com `latest.release` para detectar mudanças.
- **Nome `$suspendImpl`:** é um detalhe do compilador Kotlin.
- **Método default de interface:** a classe que o herda ganha um método anotado próprio; sobram
  dois spans (sem a extensão são três).
- **Funções `final`** com máquina de estados já perdem o contexto em `withContext` de outro
  dispatcher no agente 2.34.0. A extensão não altera isso.
- **Tail call para outro dispatcher:** no agente 2.34.0, o chamador é retomado na thread do
  chamado, com ou sem a extensão. O
  [PR 21086](https://github.com/open-telemetry/opentelemetry-java-instrumentation/pull/21086)
  corrige (validado no commit `a3a171c`, agente `3.0.0-SNAPSHOT`); não altera o caso acima.
- **`inheritContext = false`** não teve efeito em funções `open suspend` nos testes, com ou sem a
  extensão.

## Testes

Os testes sobem uma JVM com o agente, sem e com a extensão, recebem os spans por OTLP e comparam.

```bash
./gradlew test
./gradlew test -PagentVersion=2.33.1 -PkotlinVersion=2.4.21
./gradlew test -PagentJar=/caminho/opentelemetry-javaagent.jar   # agente compilado localmente
```
