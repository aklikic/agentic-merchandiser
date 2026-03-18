package com.example.api;

import akka.http.javadsl.model.HttpRequest;
import akka.javasdk.annotations.Acl;
import akka.javasdk.annotations.http.Get;
import akka.javasdk.annotations.http.HttpEndpoint;
import akka.javasdk.http.HttpResponses;

/**
 * Serves the single-page demo UI from src/main/resources/static-resources/.
 */
@HttpEndpoint
@Acl(allow = @Acl.Matcher(principal = Acl.Principal.ALL))
public class UIEndpoint {

    @Get("/")
    public akka.http.javadsl.model.HttpResponse index() {
        return HttpResponses.staticResource("index.html");
    }

    @Get("/static/**")
    public akka.http.javadsl.model.HttpResponse staticFiles(HttpRequest request) {
        return HttpResponses.staticResource(request, "/static/");
    }
}