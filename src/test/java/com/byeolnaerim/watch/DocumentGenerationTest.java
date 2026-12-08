package com.byeolnaerim.watch;

import com.byeolnaerim.watch.document.asyncapi.rsocket.RsoketAsyncApiJsonFileWatcher;
import com.byeolnaerim.watch.document.swagger.SwaggerJsonFileWatcher;
import com.byeolnaerim.watch.route.HandlerGenerator;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

class DocumentGenerationTest {
    @TempDir Path dir;
    private final JsonMapper json = new JsonMapper();

    @Test void chainedPredicatesKeepTheRegisteredHandlerAndPath() throws Exception {
        Files.writeString(dir.resolve("Routes.java"), """
            import static org.springframework.web.reactive.function.server.RouterFunctions.route;
            import static org.springframework.web.reactive.function.server.RequestPredicates.*;
            import static org.springframework.http.MediaType.APPLICATION_JSON;
            import static org.springframework.http.HttpMethod.GET;
            import org.springframework.context.annotation.Bean;
            import org.springframework.web.reactive.function.server.*;
            import reactor.core.publisher.Mono;
            class Routes {
                Mono<ServerResponse> text(ServerRequest r) { return ServerResponse.ok().bodyValue("text"); }
                Mono<ServerResponse> number(ServerRequest r) { return ServerResponse.ok().bodyValue(7); }
                @Bean RouterFunction<ServerResponse> routes() {
                    return route().path("/api", b -> b.GET("/direct", accept(APPLICATION_JSON), this::text)).build()
                        .andNest(path("/v1").or(path("/v2")), route(GET("/index"), this::text))
                        .andRoute(GET("/one").or(GET("/two")).and(accept(APPLICATION_JSON)), this::text)
                        .andRoute(method(GET).and(path("/items/{id}")), this::number);
                }
            }
            """);
        Path file = dir.resolve("swagger.json");
        new SwaggerJsonFileWatcher(SwaggerJsonFileWatcher.Config.builder()
            .watchDirectory(dir.toString()).swaggerOutputFile(file.toString()).build()).runGenerateTask().block();
        var doc = json.readTree(file.toFile());
        assertEquals("3.2.1", doc.get("openapi").asString());
        var paths = doc.get("paths");
        assertEquals(6, paths.size());
        for (String path : new String[]{"/api/direct", "/one", "/two", "/v1/index", "/v2/index"})
            assertEquals("string", paths.get(path).at("/get/responses/200/content/text~1plain/schema/type").asString());
        assertEquals("application/json", paths.get("/api/direct").at("/get/responses/200/content/text~1plain/x-webflux-accept").asString());
        var byId = paths.get("/items/{id}");
        assertEquals("integer", byId.at("/get/responses/200/content/application~1json/schema/type").asString());
        assertTrue(byId.at("/get/parameters/0/required").asBoolean());
    }

    @Test void rsocketOperationsReferenceAddressRequestAndReply() throws Exception {
        Files.writeString(dir.resolve("Books.java"), """
            import org.springframework.stereotype.Controller;
            import org.springframework.messaging.handler.annotation.*;
            import reactor.core.publisher.*;
            @Controller class Books {
                @MessageMapping("books.list") Flux<String> list() { return Flux.just("a"); }
                @MessageMapping("books.chat") Flux<String> chat(@Payload Flux<String> input) { return input; }
                @MessageMapping("books.publisher") Flux<String> publish(@Payload org.reactivestreams.Publisher<String> input) { return Flux.from(input); }
                @MessageMapping("books.seen") Mono<Void> seen(@Payload String name) { return Mono.empty(); }
            }
            """);
        Path file = dir.resolve("asyncapi.json");
        new RsoketAsyncApiJsonFileWatcher(RsoketAsyncApiJsonFileWatcher.Config.builder()
            .watchDirectory(dir.toString()).asyncApiOutputFile(file.toString()).build()).runGenerateTask().block();
        var doc = json.readTree(file.toFile());
        assertEquals("3.1.0", doc.get("asyncapi").asString());
        var list = doc.at("/operations/books_list");
        assertEquals("receive", list.get("action").asString());
        var channel = doc.at(list.at("/channel/$ref").asString().substring(1));
        assertEquals("books.list", channel.get("address").asString());
        var reply = doc.at(list.at("/reply/messages/0/$ref").asString().substring(1));
        var message = doc.at(reply.get("$ref").asString().substring(1));
        assertEquals("string", message.at("/payload/type").asString());
        assertEquals("requestStream", message.at("/x-rsocket/interaction").asString());
        assertFalse(doc.at("/operations/books_seen").has("reply"));
        var request = doc.at("/components/messages/Books_chat_Request");
        assertEquals("requestChannel", request.at("/x-rsocket/interaction").asString());
        assertEquals("requestChannel", doc.at("/components/messages/Books_publish_Request/x-rsocket/interaction").asString());
        assertEquals("requestChannel", doc.at("/components/messages/Books_chat_Response/x-rsocket/interaction").asString());
    }

    @Test void scaffoldsEachGroupAndChainedPlaceholderOnce() throws Exception {
        Path file = dir.resolve("Routes.java");
        Files.writeString(file, """
            package fixture;
            import static org.springframework.web.reactive.function.server.RouterFunctions.route;
            import static org.springframework.web.reactive.function.server.RequestPredicates.*;
            import org.springframework.web.reactive.function.server.*;
            class Routes {
                RouterFunction<ServerResponse> books() {
                    return route().path("/one", b -> b.GET("/first", null))
                        .path("/two", b -> b.PATCH("/second", r -> null)).build()
                        .andRoute(GET("/third"), null);
                }
            }
            """);
        var watcher = new HandlerGenerator(HandlerGenerator.Config.builder()
            .rootPath(dir.toString()).routerPackage("fixture").handlerPackage("fixture.handler")
            .handlerOutputDir(dir.resolve("handler").toString()).scanWholeProject(true).build());
        assertTrue(watcher.generateFiles());
        String source = Files.readString(file);
        for (String reference : new String[]{"oneHandler::first", "twoHandler::second", "booksHandler::third"})
            assertTrue(source.contains(reference), source);
        assertFalse(watcher.generateFiles());
    }
    @Test void constantRoutesNegotiatedBodiesAndConstrainedVariables() throws Exception {
        Files.writeString(dir.resolve("Routes.java"), """
            import static org.springframework.web.reactive.function.server.RouterFunctions.route;
            import static org.springframework.web.reactive.function.server.RequestPredicates.*;
            import static org.springframework.http.MediaType.*;
            import org.springframework.context.annotation.Bean;
            import org.springframework.web.reactive.function.server.*;
            import reactor.core.publisher.*;
            class Routes {
                static final String ROOT = "/books";
                static final String DETAIL = "/{id:[0-9]{2,4}}";
                Mono<ServerResponse> text(ServerRequest r) { return ServerResponse.ok().bodyValue(r.pathVariable("id")); }
                Mono<ServerResponse> label(ServerRequest r) { return ServerResponse.ok().contentType(TEXT_PLAIN).bodyValue("book"); }
                Mono<ServerResponse> number(ServerRequest r) { return ServerResponse.ok().bodyValue(3); }
                Mono<ServerResponse> events(ServerRequest r) { return ServerResponse.ok().contentType(TEXT_EVENT_STREAM).body(Flux.just("a"),String.class); }
                @Bean RouterFunction<ServerResponse> books() {
                    var predicate = GET(ROOT + DETAIL);
                    var json = accept(APPLICATION_JSON);
                    return route().path(ROOT, b -> b.GET("/events", this::events)).build()
                        .andRoute(predicate, this::text)
                        .andRoute(GET(ROOT + "/alt/{id:[A-Z]+}"), this::text)
                        .andRoute(GET(ROOT + "/alt/{id:[0-9]+}"), this::text)
                        .andRoute(GET(ROOT).and(json), this::number)
                        .andRoute(GET(ROOT).and(accept(TEXT_PLAIN)), this::label);
                }
            }
            """);
        Path file = dir.resolve("swagger.json");
        new SwaggerJsonFileWatcher(SwaggerJsonFileWatcher.Config.builder().watchDirectory(dir.toString())
            .swaggerOutputFile(file.toString()).build()).runGenerateTask().block();
        var paths = json.readTree(file.toFile()).get("paths");
        var params = paths.get("/books/{id}").at("/get/parameters");
        assertEquals(1, params.size());
        assertEquals("id", params.get(0).get("name").asString());
        assertEquals("^(?:[0-9]{2,4})$", params.get(0).at("/schema/pattern").asString());
        var alternate = paths.get("/books/alt/{id}").at("/get/parameters");
        assertEquals(1, alternate.size());
        var patterns = alternate.get(0).at("/schema/anyOf");
        assertEquals(2, patterns.size());
        assertEquals(java.util.Set.of("^(?:[A-Z]+)$", "^(?:[0-9]+)$"), java.util.Set.of(
            patterns.get(0).get("pattern").asString(), patterns.get(1).get("pattern").asString()));
        var content = paths.get("/books").at("/get/responses/200/content");
        assertEquals("string", content.at("/text~1plain/schema/type").asString());
        assertEquals("integer", content.at("/application~1json/schema/type").asString());
        assertEquals("string", paths.get("/books/events").at("/get/responses/200/content/text~1event-stream/itemSchema/properties/data/type").asString());
    }

    @Test void injectedAliasStillCompilesAfterScaffolding() throws Exception {
        Path file = dir.resolve("Router.java");
        Path handlerDir = Files.createDirectories(dir.resolve("handler"));
        Path handler = handlerDir.resolve("BooksHandler.java");
        Files.writeString(handler, """
            package fixture.handler;
            import org.springframework.web.reactive.function.server.*;
            import reactor.core.publisher.Mono;
            public class BooksHandler {
                public Mono<ServerResponse> find(ServerRequest request) { return ServerResponse.ok().build(); }
            }
            """);
        Files.writeString(file, """
            package fixture;
            import fixture.handler.BooksHandler;
            import org.springframework.web.reactive.function.server.*;
            public class Router {
                static final String ROOT = "/books";
                static final String FIND = "/find";
                RouterFunction<ServerResponse> books(BooksHandler h) {
                    var predicate = RequestPredicates.GET(FIND);
                    return RouterFunctions.route().path(ROOT, b -> b.route(predicate, null)).build();
                }
            }
            """);
        var watcher = new HandlerGenerator(HandlerGenerator.Config.builder().rootPath(dir.toString()).routerPackage("fixture")
            .handlerPackage("fixture.handler").handlerOutputDir(handlerDir.toString()).scanWholeProject(true).build());
        assertTrue(watcher.generateFiles());
        assertTrue(Files.readString(file).contains("h::find"));
        assertFalse(watcher.generateFiles());
        var classes = java.util.List.of(org.springframework.web.reactive.function.server.ServerRequest.class,
            org.springframework.core.SpringVersion.class, org.springframework.http.HttpStatus.class,
            reactor.core.publisher.Mono.class, org.reactivestreams.Publisher.class,
            org.springframework.beans.factory.annotation.Autowired.class);
        String cp = classes.stream().map(c -> java.net.URI.create(c.getProtectionDomain().getCodeSource().getLocation().toString()))
            .map(Path::of).map(Path::toString).collect(java.util.stream.Collectors.joining(java.io.File.pathSeparator));
        assertEquals(0, javax.tools.ToolProvider.getSystemJavaCompiler().run(null, null, null,
            "-classpath", cp, "-d", dir.toString(), handler.toString(), file.toString()));
    }

}
