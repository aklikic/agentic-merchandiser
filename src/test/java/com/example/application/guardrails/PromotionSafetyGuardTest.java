package com.example.application.guardrails;

import akka.javasdk.agent.GuardrailContext;
import com.typesafe.config.Config;
import com.typesafe.config.ConfigFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

public class PromotionSafetyGuardTest {

    private PromotionSafetyGuard guard;

    /** Minimal GuardrailContext stub backed by an empty config (uses 30% default ceiling). */
    private static GuardrailContext stubContext(Config config) {
        return new GuardrailContext() {
            @Override public String name() { return "promotion-safety"; }
            @Override public Config config() { return config; }
        };
    }

    @BeforeEach
    public void setUp() {
        guard = new PromotionSafetyGuard(stubContext(ConfigFactory.empty()));
    }

    @Test
    public void testPassesWhenNoDiscountMentioned() {
        var result = guard.evaluate("Increase collaborative filtering weight from 0.2 to 0.5.");
        assertThat(result.passed()).isTrue();
    }

    @Test
    public void testPassesWhenDiscountBelowCeiling() {
        var result = guard.evaluate("Apply a 15% discount on compact grills through Memorial Day.");
        assertThat(result.passed()).isTrue();
    }

    @Test
    public void testPassesAtExactCeiling() {
        var result = guard.evaluate("Apply a 30% discount on selected items.");
        assertThat(result.passed()).isTrue();
    }

    @Test
    public void testBlocksWhenDiscountExceedsCeiling() {
        var result = guard.evaluate("Apply a 40% discount on outdoor grills to boost conversion.");
        assertThat(result.passed()).isFalse();
        assertThat(result.explanation()).contains("40");
    }

    @Test
    public void testBlocksDecimalDiscountExceedingCeiling() {
        var result = guard.evaluate("Apply a 31.5% discount on top-selling grills.");
        assertThat(result.passed()).isFalse();
    }

    @Test
    public void testBlocksFirstViolationInMultipleDiscounts() {
        var result = guard.evaluate("10% off accessories, 50% off grills, 20% off covers.");
        assertThat(result.passed()).isFalse();
        assertThat(result.explanation()).contains("50");
    }

    @Test
    public void testPassesMultipleDiscountsAllBelowCeiling() {
        var result = guard.evaluate("10% off accessories, 25% off grills, 20% off covers.");
        assertThat(result.passed()).isTrue();
    }
}