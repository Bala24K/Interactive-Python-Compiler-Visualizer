package com.compiler;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Simple test harness to invoke ProgramRunner with assembly source from a file.
 * Usage: java -cp target/compiler-backend-1.0-SNAPSHOT.jar com.compiler.TestRunner <assembly-file>
 */
public class TestRunner {
    public static void main(String[] args) {
        if (args.length != 1) {
            System.err.println("Usage: java -cp <jar> com.compiler.TestRunner <assembly-file>");
            System.exit(1);
        }
        Path asmPath = Path.of(args[0]);
        try {
            List<String> lines = Files.readAllLines(asmPath);
            ProgramRunner.RunResult result = ProgramRunner.run(lines);
            System.out.println("Command: " + result.command);
            System.out.println("Exit code: " + result.exitCode);
            System.out.println("Stdout:\n" + result.stdout);
            System.out.println("Stderr:\n" + result.stderr);
            if (result.error != null) {
                System.out.println("Error: " + result.error);
            }
        } catch (IOException e) {
            System.err.println("Failed to read assembly file: " + e.getMessage());
            System.exit(1);
        }
    }
}
