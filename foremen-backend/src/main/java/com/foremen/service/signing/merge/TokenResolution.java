package com.foremen.service.signing.merge;

import java.util.List;
import java.util.Map;

/**
 * Placeholder resolution that does not rewrite the template body. {@code tokens} holds only the
 * names that resolved to a value, in first-appearance order. {@code unresolved} is the rest, in
 * the same order.
 */
public record TokenResolution(Map<String, String> tokens, List<String> unresolved) {
}
