package dev.omatheusmesmo.qlawkus.it.langfuse;

import io.quarkus.test.common.ResourceArg;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusIntegrationTest;

/** An instance configured for 0.11.3, its keystore included, keeps exporting. */
@QuarkusIntegrationTest
@WithTestResource(value = ExportFixture.class, initArgs = @ResourceArg(name = ExportFixture.SETTINGS, value = "quarkus.langfuse"))
class EarlierSettingNamesIT extends LangfuseExport {
}
