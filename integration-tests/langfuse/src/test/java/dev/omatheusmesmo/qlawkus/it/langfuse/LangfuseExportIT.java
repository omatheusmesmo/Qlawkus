package dev.omatheusmesmo.qlawkus.it.langfuse;

import io.quarkus.test.common.ResourceArg;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusIntegrationTest;

@QuarkusIntegrationTest
@WithTestResource(value = ExportFixture.class, initArgs = @ResourceArg(name = ExportFixture.SETTINGS, value = "quarkus.ai-telemetry.langfuse"))
class LangfuseExportIT extends LangfuseExport {
}
