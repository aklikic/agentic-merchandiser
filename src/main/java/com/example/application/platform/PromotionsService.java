package com.example.application.platform;

import akka.Done;
import akka.javasdk.annotations.Description;
import akka.javasdk.annotations.FunctionTool;
import java.util.List;

/**
 * Promotions service contract.
 * Read methods are annotated with @FunctionTool so agents can call them.
 * Write methods are called directly by ApprovedChangesConsumer.
 */
public interface PromotionsService {

    record Promotion(
        String promotionId,
        String name,
        double discountPercent,
        List<String> applicableCategories,
        String startDate,
        String endDate,
        double clickThroughVsBaseline,
        double conversionVsBaseline) {}

    @FunctionTool(description = "Returns active promotions for a product category, including discount percentage and performance metrics vs baseline. Use this to identify underperforming promotions that may be contributing to low conversion.")
    List<Promotion> getActivePromotions(
        @Description("The product category identifier, e.g. 'outdoor-grills'") String category);

    Done applyPromotionChange(String category, String description);
}