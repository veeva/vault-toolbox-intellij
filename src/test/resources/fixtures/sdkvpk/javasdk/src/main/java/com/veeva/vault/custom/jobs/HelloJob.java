package com.veeva.vault.custom.jobs;

/**
 * Golden fixture Java SDK source for the Build SDK VPK golden test. Not a
 * real Vault job; exists only so the golden test has a Java SDK file to
 * copy verbatim.
 */
public class HelloJob {

    /**
     * @return the fixed greeting "hello from sdk vpk"
     */
    public String sayHello() {
        return "hello from sdk vpk";
    }
}
