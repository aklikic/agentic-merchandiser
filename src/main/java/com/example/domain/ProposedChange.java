package com.example.domain;

import com.example.domain.enums.ChangeStatus;
import com.example.domain.enums.ChangeType;

public record ProposedChange(
    String changeId,
    ChangeType type,
    String description,
    String projectedImpact,
    ChangeStatus status,
    String rejectionReason) {

    public ProposedChange withStatus(ChangeStatus newStatus) {
        return new ProposedChange(changeId, type, description, projectedImpact, newStatus, rejectionReason);
    }

    public ProposedChange withRejectionReason(String reason) {
        return new ProposedChange(changeId, type, description, projectedImpact, status, reason);
    }
}