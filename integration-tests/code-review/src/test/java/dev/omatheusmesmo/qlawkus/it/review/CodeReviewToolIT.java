package dev.omatheusmesmo.qlawkus.it.review;

import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;

import io.quarkus.test.junit.QuarkusIntegrationTest;

@QuarkusIntegrationTest
@DisabledOnOs(OS.WINDOWS)
class CodeReviewToolIT extends CodeReviewToolTest {
}
