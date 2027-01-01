package dev.omatheusmesmo.qlawkus.it.markdown;

import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusIntegrationTest;

/** The same in the packaged application, where a native image could lack one of the algorithms. */
@QuarkusIntegrationTest
@QuarkusTestResource(value = ForeignMemoryIT.EmptyAgent.class, restrictToAnnotatedClass = true)
class EncryptedArchiveIT extends EncryptedArchiveTest {
}
