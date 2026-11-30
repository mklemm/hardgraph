/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

import java.lang.instrument.Instrumentation;
import org.slf4j.LoggerFactory;
import org.slf4j.helpers.NOPLoggerFactory;

/** Routes startup diagnostics to the application's SLF4J provider when available. */
public final class LazyReferenceAgent {
    public static void premain(String options, Instrumentation instrumentation) {
        LazyReferenceEnhancer.startAgent(options, instrumentation, diagnostics());
    }

    private static LazyReferenceEnhancer.Diagnostics diagnostics() {
        try {
            if (!(LoggerFactory.getILoggerFactory() instanceof NOPLoggerFactory)) {
                var logger = LoggerFactory.getLogger("net.codesup.hardgraph.enhancement");
                return (level, message, failure) -> {
                    var event = level == System.Logger.Level.ERROR ? logger.atError() : logger.atWarn();
                    event.setCause(failure).log(message);
                };
            }
        } catch (LinkageError ignored) {
            // The agent can run before an application has made SLF4J available.
        }
        return new LazyReferenceEnhancer.PlatformDiagnostics();
    }
}
