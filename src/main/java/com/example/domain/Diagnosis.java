package com.example.domain;

import java.util.List;

public record Diagnosis(
    List<String> rootCauses,
    String evidenceSummary) {
}