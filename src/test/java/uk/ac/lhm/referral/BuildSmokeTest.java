package uk.ac.lhm.referral;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class BuildSmokeTest {

    @Test
    void compilesAndRunsJava17BytecodeWithJupiter() throws IOException {
        InputStream classFile = BuildSmokeTest.class.getResourceAsStream("BuildSmokeTest.class");
        assertNotNull(classFile, "The compiled smoke test class should be on the test classpath");

        try (DataInputStream bytecode = new DataInputStream(classFile)) {
            assertEquals(0xCAFEBABE, bytecode.readInt(), "Class file signature");
            assertEquals(0, bytecode.readUnsignedShort(), "Non-preview class file");
            assertEquals(61, bytecode.readUnsignedShort(), "Java 17 class file major version");
        }
    }
}
