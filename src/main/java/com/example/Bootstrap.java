package com.example;

import akka.javasdk.DependencyProvider;
import akka.javasdk.ServiceSetup;
import akka.javasdk.annotations.Setup;
import com.example.application.SignalTopicConsumer;
import com.example.application.platform.AnalyticsClient;
import com.example.application.platform.AnalyticsService;
import com.example.application.platform.PromotionsClient;
import com.example.application.platform.PromotionsService;
import com.example.application.platform.RecommendationsClient;
import com.example.application.platform.RecommendationsService;
import com.example.application.platform.SearchClient;
import com.example.application.platform.SearchService;
import com.typesafe.config.Config;

import java.util.Set;

@Setup
public class Bootstrap implements ServiceSetup {

    private final Config appConfig;
    private final SearchService searchService = new SearchClient();
    private final PromotionsService promotionsService = new PromotionsClient();
    private final RecommendationsService recommendationsService = new RecommendationsClient();
    private final AnalyticsService analyticsService = new AnalyticsClient();

    public Bootstrap(Config appConfig) {
        this.appConfig = appConfig;
    }

    @Override
    public Set<Class<?>> disabledComponents() {
        boolean enabled = appConfig.hasPath("com.example.signal-consumer-enabled")
                && appConfig.getBoolean("com.example.signal-consumer-enabled");
        return enabled ? Set.of() : Set.of(SignalTopicConsumer.class);
    }

    @Override
    public DependencyProvider createDependencyProvider() {
        return new DependencyProvider() {
            @SuppressWarnings("unchecked")
            @Override
            public <T> T getDependency(Class<T> clazz) {
                if (clazz == SearchService.class) return (T) searchService;
                if (clazz == PromotionsService.class) return (T) promotionsService;
                if (clazz == RecommendationsService.class) return (T) recommendationsService;
                if (clazz == AnalyticsService.class) return (T) analyticsService;
                throw new RuntimeException("No such dependency found: " + clazz);
            }
        };
    }
}