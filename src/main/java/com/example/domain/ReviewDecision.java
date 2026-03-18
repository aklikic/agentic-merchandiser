package com.example.domain;

import com.example.domain.enums.DecisionType;

public record ReviewDecision(
    String changeId,
    DecisionType decision,
    String reason) {
}