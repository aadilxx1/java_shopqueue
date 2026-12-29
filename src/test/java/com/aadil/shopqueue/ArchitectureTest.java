package com.aadil.shopqueue;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

/** Enforces the package rules from CLAUDE.md so they can't silently erode. */
@AnalyzeClasses(packages = "com.aadil.shopqueue", importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

    @ArchTest
    static final ArchRule workerDoesNotDependOnJob = noClasses()
            .that().resideInAPackage("..worker..")
            .should().dependOnClassesThat().resideInAPackage("..job..")
            .allowEmptyShould(true);

    /** The client must be extractable into its own library, so it can't reach into the queue. */
    @ArchTest
    static final ArchRule clientDoesNotDependOnJob = noClasses()
            .that().resideInAPackage("..client..")
            .should().dependOnClassesThat().resideInAPackage("..job..")
            .allowEmptyShould(true);

    @ArchTest
    static final ArchRule orderDoesNotDependOnJob = noClasses()
            .that().resideInAPackage("..order..")
            .should().dependOnClassesThat().resideInAPackage("..job..")
            .allowEmptyShould(true);

    /** The queue stays domain-agnostic: it knows nothing about the store or its accounts. */
    @ArchTest
    static final ArchRule jobDoesNotDependOnStorePackages = noClasses()
            .that().resideInAPackage("..job..")
            .should().dependOnClassesThat().resideInAnyPackage("..order..", "com.aadil.shopqueue.security..")
            .allowEmptyShould(true);

    /** Store packages reach the queue only through JobQueueClient. */
    @ArchTest
    static final ArchRule securityDoesNotDependOnQueueInternals = noClasses()
            .that().resideInAPackage("com.aadil.shopqueue.security..")
            .should().dependOnClassesThat().resideInAnyPackage("..job..", "..worker..", "..client..")
            .allowEmptyShould(true);

    /** order/ reads the caller from the token's claims, not from security/'s classes. */
    @ArchTest
    static final ArchRule orderAndSecurityAreIndependent = noClasses()
            .that().resideInAPackage("..order..")
            .should().dependOnClassesThat().resideInAPackage("com.aadil.shopqueue.security..")
            .allowEmptyShould(true);

    @ArchTest
    static final ArchRule securityDoesNotDependOnOrder = noClasses()
            .that().resideInAPackage("com.aadil.shopqueue.security..")
            .should().dependOnClassesThat().resideInAPackage("..order..")
            .allowEmptyShould(true);

    /** The worker and client are generic queue plumbing; the store lives only in order/. */
    @ArchTest
    static final ArchRule queuePlumbingDoesNotDependOnOrder = noClasses()
            .that().resideInAnyPackage("..worker..", "..client..")
            .should().dependOnClassesThat().resideInAnyPackage("..order..", "com.aadil.shopqueue.security..")
            .allowEmptyShould(true);

    /**
     * The catalog is a building block: orders use it, it uses nobody. (order/ may call
     * catalog/'s InventoryService directly; both are plain database work in one process.)
     */
    @ArchTest
    static final ArchRule catalogDependsOnNoOtherFeature = noClasses()
            .that().resideInAPackage("..catalog..")
            .should().dependOnClassesThat()
            .resideInAnyPackage("..job..", "..worker..", "..client..", "..order..", "com.aadil.shopqueue.security..")
            .allowEmptyShould(true);

    @ArchTest
    static final ArchRule queueDoesNotDependOnCatalog = noClasses()
            .that().resideInAnyPackage("..job..", "..worker..", "..client..")
            .should().dependOnClassesThat().resideInAPackage("..catalog..")
            .allowEmptyShould(true);

    /** common/ is shared by every feature, so it can't depend on any of them. */
    @ArchTest
    static final ArchRule commonDependsOnNoFeature = noClasses()
            .that().resideInAPackage("..common..")
            .should().dependOnClassesThat()
            .resideInAnyPackage("..job..", "..worker..", "..client..", "..order..", "..catalog..",
                    "com.aadil.shopqueue.security..")
            .allowEmptyShould(true);
}
