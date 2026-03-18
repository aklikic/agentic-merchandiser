package com.example.application.guardrails;

import akka.javasdk.agent.GuardrailContext;
import akka.javasdk.agent.TextGuardrail;

import java.util.regex.Pattern;

/**
 * Guardrail that blocks promotion proposals exceeding a 30% discount ceiling.
 *
 * Applied as deployment-time policy via application.conf — never instantiated
 * or called from application code directly.
 */
public class PromotionSafetyGuard implements TextGuardrail {

    private static final Pattern DISCOUNT_PATTERN =
            Pattern.compile("\\b(\\d+(?:\\.\\d+)?)\\s*%", Pattern.CASE_INSENSITIVE);

    private final double discountCeiling;

    public PromotionSafetyGuard(GuardrailContext context) {
        this.discountCeiling = context.config().hasPath("discount-ceiling-percent")
                ? context.config().getDouble("discount-ceiling-percent")
                : 30.0;
    }

    @Override
    public Result evaluate(String text) {
        var matcher = DISCOUNT_PATTERN.matcher(text);
        while (matcher.find()) {
            double pct = Double.parseDouble(matcher.group(1));
            if (pct > discountCeiling) {
                return new Result(false,
                        "Proposal contains a %.0f%% discount which exceeds the %.0f%% ceiling."
                                .formatted(pct, discountCeiling));
            }
        }
        return Result.OK;
    }
}