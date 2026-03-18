package com.example.application;

import akka.javasdk.annotations.Component;
import akka.javasdk.annotations.Consume;
import akka.javasdk.client.ComponentClient;
import akka.javasdk.consumer.Consumer;
import com.example.domain.AnalyticsSignal;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Consumes AnalyticsSignal messages from the "analytics-signals" topic and
 * forwards each signal to the appropriate MerchandiserWorkflow instance.
 *
 * Disabled at runtime by default (see Bootstrap.disabledComponents and
 * application.conf signal-consumer-enabled flag). Enable when a real
 * analytics pipeline is connected.
 */
@Component(id = "signal-topic-consumer")
@Consume.FromTopic("analytics-signals")
public class SignalTopicConsumer extends Consumer {

    private static final Logger log = LoggerFactory.getLogger(SignalTopicConsumer.class);

    private final ComponentClient componentClient;

    public SignalTopicConsumer(ComponentClient componentClient) {
        this.componentClient = componentClient;
    }

    public Effect onSignal(AnalyticsSignal signal) {
        var workflowId = signal.category() + "-" + signal.metricName();
        log.info("[signal-consumer] Received signal for category='{}' metric='{}' — routing to workflow '{}'",
                signal.category(), signal.metricName(), workflowId);

        componentClient
                .forWorkflow(workflowId)
                .method(MerchandiserWorkflow::start)
                .invoke(signal);

        return effects().done();
    }
}