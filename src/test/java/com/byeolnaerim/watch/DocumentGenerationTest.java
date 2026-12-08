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
            assertEquals("string", paths.get(path).at("/get/responses/200/content/application~1json/schema/type").asString());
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
}
