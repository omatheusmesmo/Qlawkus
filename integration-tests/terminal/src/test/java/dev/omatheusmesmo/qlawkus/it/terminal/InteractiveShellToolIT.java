package dev.omatheusmesmo.qlawkus.it.terminal;

import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

import io.quarkus.test.junit.QuarkusIntegrationTest;

@QuarkusIntegrationTest
@EnabledOnOs(OS.LINUX)
class InteractiveShellToolIT extends InteractiveShellToolTest {
}
