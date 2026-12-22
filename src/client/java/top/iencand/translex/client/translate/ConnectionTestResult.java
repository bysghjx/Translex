package top.iencand.translex.client.translate;

/**
 * Platform-neutral outcome of testing an AI provider connection.
 */
public record ConnectionTestResult(boolean success, String message) {
}
