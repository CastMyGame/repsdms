package com.reps.demogcloud.services.tenancy;

import com.reps.demogcloud.services.*;
import com.reps.demogcloud.services.currency.*;
import org.bson.Document;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.MvcResult;
import java.nio.file.Path;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/** Real HTTP/security/controller/services/repositories and transactions; synthetic legacy mode only. */
@ContextConfiguration(initializers=LegacyTemplateWorkflowMongoTest.LegacyBootstrap.class,inheritInitializers=false)
class LegacyCurrencyResetMongoTest extends CanonicalAcceptanceFixture {
    static final String ROUTE="/employees/v1/Same%20School";
    @BeforeEach void legacyOnly()throws Exception {
        assertNull(app.getBean(WorkflowAccessService.class).canonical());
        for(Class<?> type:List.of(CanonicalWorkflowAccess.class,CanonicalCoreWorkflows.class,CanonicalDomainAccess.class,CanonicalCurrencyTransactions.class))
            assertTrue(app.getBeansOfType(type).isEmpty());
        for(String part:List.of("core","domain","currency","email"))assertEquals("false",app.getEnvironment().getProperty("reps.tenancy."+part+"-preparation-enabled"));
        assertEquals("false",app.getEnvironment().getProperty("reps.tenancy.id-enforcement-enabled"));
        for(Class<?> type:List.of(CurrencyService.class,CurrencyTransactions.class,UserAdministrationService.class,WorkflowAccessService.class))
            assertEquals(Path.of("target/classes").toAbsolutePath().normalize(),Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI()).toAbsolutePath().normalize());
    }
    void set(String collection,String id,String field,Object value){mongo.getCollection(collection).updateOne(new Document("_id",id),new Document("$set",new Document(field,value)));}
    void unset(String collection,String id,String field){mongo.getCollection(collection).updateOne(new Document("_id",id),new Document("$unset",new Document(field,"")));}
    Document row(String collection,String id){return mongo.getCollection(collection).find(new Document("_id",id)).first();}
    void uniqueSchool(){
        set("schools","school-B","schoolName","Other School");
        for(String c:List.of("users","employee","students"))mongo.getCollection(c).updateMany(new Document("tenantSchoolId","school-B"),new Document("$set",new Document("school","Other School")));
    }
    MvcResult reset(String actor,String action)throws Exception {
        return mvc.perform(put(java.net.URI.create(ROUTE)).header("Authorization","Bearer "+token(actor)).header("X-REPS-Action-Id",action)).andReturn();
    }
    void deniedReset(String actor,String action)throws Exception {
        String before=snapshot();int sends=org.mockito.Mockito.mockingDetails(smtp).getInvocations().size();
        assertEquals(403,reset(actor,action).getResponse().getStatus());
        assertEquals(before,snapshot(),"Denied reset changed application records or receipts");
        assertEquals(sends,org.mockito.Mockito.mockingDetails(smtp).getInvocations().size());
    }
    Document receipt(){return mongo.getCollection("currency_operations").find(new Document("kind","RESET_STAFF_BUDGETS")).first();}
    @Test void duplicateSchoolNamesCannotSelectAnotherSchool()throws Exception {
        deniedReset("adminA",UUID.randomUUID().toString());deniedReset("adminB",UUID.randomUUID().toString());
    }
    @Test void staleMatchingLabelCannotResetCanonicallyForeignEmployee()throws Exception {
        uniqueSchool();set("employee","otherB","school","Same School");
        deniedReset("adminA",UUID.randomUUID().toString());assertNull(receipt());
        assertEquals(30,row("employee","otherA").getInteger("currency"));assertEquals(30,row("employee","otherB").getInteger("currency"));
    }
    @ParameterizedTest @ValueSource(strings={"empty-owner","malformed-owner","unknown-owner","account-conflict","account-empty-owner","account-malformed-owner","account-unknown-owner","duplicate-account","duplicate-profile","unknown-school"})
    void unsafeSelectedTargetEvidenceDeniesWholeBatch(String mode)throws Exception {
        uniqueSchool();
        switch(mode){
            case "empty-owner"->set("employee","otherA","tenantSchoolId","");
            case "malformed-owner"->set("employee","otherA","tenantSchoolId"," school-A ");
            case "unknown-owner"->set("employee","otherA","tenantSchoolId","missing");
            case "account-conflict"->set("users","otherA","tenantSchoolId","school-B");
            case "account-empty-owner"->set("users","otherA","tenantSchoolId","");
            case "account-malformed-owner"->set("users","otherA","tenantSchoolId"," school-A ");
            case "account-unknown-owner"->set("users","otherA","tenantSchoolId","missing");
            case "duplicate-account"->{var d=new Document(row("users","otherA"));d.put("_id","duplicate-account");mongo.getCollection("users").insertOne(d);}
            case "duplicate-profile"->{var d=new Document(row("employee","otherA"));d.put("_id","duplicate-profile");mongo.getCollection("employee").insertOne(d);}
            case "unknown-school"->{set("employee","otherB","school","Same School");mongo.getCollection("schools").deleteOne(new Document("_id","school-B"));}
        }
        deniedReset("adminA",UUID.randomUUID().toString());assertNull(receipt());
    }
    @ParameterizedTest @ValueSource(strings={"missing-school","conflicting-profile","malformed-account","missing-profile","ambiguous-unbound"})
    void actorOrRequestedSchoolWithoutReliableEvidenceFailsClosed(String mode)throws Exception {
        uniqueSchool();
        switch(mode){
            case "missing-school"->mongo.getCollection("schools").deleteOne(new Document("_id","school-A"));
            case "conflicting-profile"->set("employee","adminA","tenantSchoolId","school-B");
            case "malformed-account"->set("users","adminA","tenantSchoolId"," school-A ");
            case "missing-profile"->mongo.getCollection("employee").deleteOne(new Document("_id","adminA"));
            case "ambiguous-unbound"->{set("schools","school-B","schoolName","Same School");unset("users","adminA","tenantSchoolId");unset("employee","adminA","tenantSchoolId");}
        }
        deniedReset("adminA",UUID.randomUUID().toString());
    }
    @ParameterizedTest @ValueSource(strings={"teacherA","guideA","childA","unassignedA"})
    void existingNonAdminRolesCannotReset(String actor)throws Exception {
        uniqueSchool();deniedReset(actor,UUID.randomUUID().toString());
    }
    @Test void unsupportedGlobalRoleDoesNotBroadenAdmin()throws Exception {
        uniqueSchool();set("users","adminA","roles",List.of(new Document("role","SUPERADMIN")));
        deniedReset("adminA",UUID.randomUUID().toString());
    }
    @ParameterizedTest @ValueSource(booleans={false,true})
    void authorizedResetPreservesBusinessRulesAndUniqueLegacyOwnership(boolean unbound)throws Exception {
        uniqueSchool();
        if(unbound)for(String c:List.of("users","employee"))mongo.getCollection(c).updateMany(new Document("tenantSchoolId","school-A"),new Document("$unset",new Document("tenantSchoolId","")));
        set("employee","teacherA","currency",0);set("employee","guideA","currency",5);set("employee","otherA","currency",50);
        set("employee","unassignedA","archived",true);
        String studentBefore=row("students","childA").toJson();String foreignBefore=row("employee","otherB").toJson();
        var r=reset("adminA",UUID.randomUUID().toString());success(r);
        var returned=app.getBean(com.fasterxml.jackson.databind.ObjectMapper.class).readTree(r.getResponse().getContentAsString());assertEquals(4,returned.size());
        for(String id:List.of("adminA","teacherA","guideA","otherA")){
            var employee=row("employee",id);assertEquals(5,employee.getInteger("currency"));
            if(unbound)assertFalse(employee.containsKey("tenantSchoolId"));else assertEquals("school-A",employee.getString("tenantSchoolId"));
        }
        assertEquals(30,row("employee","unassignedA").getInteger("currency"));assertEquals(studentBefore,row("students","childA").toJson());assertEquals(foreignBefore,row("employee","otherB").toJson());
        var receipt=receipt();assertNotNull(receipt);var amounts=receipt.get("amounts",Document.class);
        assertEquals(-25,amounts.getInteger("adminA"));assertEquals(5,amounts.getInteger("teacherA"));assertEquals(0,amounts.getInteger("guideA"));assertEquals(-45,amounts.getInteger("otherA"));
        assertEquals(4,receipt.getList("employeeIds",String.class).size());assertEquals(2,mongo.getCollection("currency_operations").countDocuments());
    }
    @Test void independentlyOwnedOrphanEmployeeRetainsExistingAdministrativeSupport()throws Exception {
        uniqueSchool();mongo.getCollection("users").deleteOne(new Document("_id","otherA"));
        success(reset("adminA",UUID.randomUUID().toString()));assertEquals(5,row("employee","otherA").getInteger("currency"));assertNull(row("users","otherA"));
    }
    @Test void archivedForeignProfileRemainsExcludedFromReset()throws Exception {
        uniqueSchool();set("employee","otherB","school","Same School");set("employee","otherB","archived",true);
        String foreign=row("employee","otherB").toJson();success(reset("adminA",UUID.randomUUID().toString()));assertEquals(foreign,row("employee","otherB").toJson());
    }
    @Test void identicalActionReplayReturnsCurrentAuthorizedTargetsWithoutAnotherReset()throws Exception {
        uniqueSchool();String action=UUID.randomUUID().toString();success(reset("adminA",action));
        set("employee","otherA","currency",3);String before=snapshot();var r=reset("adminA",action);success(r);
        assertEquals(before,snapshot());assertTrue(r.getResponse().getContentAsString().contains("otherA@example.test"));assertEquals(3,row("employee","otherA").getInteger("currency"));
    }
    @ParameterizedTest @ValueSource(strings={"foreign-profile","conflicting-account","foreign-receipt-target","missing-owner-school"})
    void replayCannotDiscloseTargetsWithChangedOrConflictingOwnership(String mode)throws Exception {
        uniqueSchool();String action=UUID.randomUUID().toString();success(reset("adminA",action));
        switch(mode){
            case "foreign-profile"->set("employee","otherA","tenantSchoolId","school-B");
            case "conflicting-account"->set("users","otherA","tenantSchoolId","school-B");
            case "foreign-receipt-target"->set("currency_operations",receipt().getString("_id"),"employeeIds",List.of("otherB"));
            case "missing-owner-school"->mongo.getCollection("schools").deleteOne(new Document("_id","school-A"));
        }
        deniedReset("adminA",action);
    }
}
