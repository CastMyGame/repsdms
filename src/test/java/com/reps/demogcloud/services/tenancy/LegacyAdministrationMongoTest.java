package com.reps.demogcloud.services.tenancy;

import com.reps.demogcloud.services.*;
import com.reps.demogcloud.security.services.AccountAccessService;
import org.bson.Document;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.context.ContextConfiguration;
import java.nio.file.Path;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** Actual HTTP/security/services/repositories in the existing synthetic fixture, with legacy adapters only. */
@ContextConfiguration(initializers=LegacyTemplateWorkflowMongoTest.LegacyBootstrap.class,inheritInitializers=false)
class LegacyAdministrationMongoTest extends CanonicalAcceptanceFixture {
    @BeforeEach void legacyOnly()throws Exception {
        assertNull(app.getBean(WorkflowAccessService.class).canonical());
        for(Class<?> type:List.of(CanonicalWorkflowAccess.class,CanonicalCoreWorkflows.class,CanonicalDomainAccess.class))assertTrue(app.getBeansOfType(type).isEmpty());
        for(String part:List.of("core","domain","currency","email"))assertEquals("false",app.getEnvironment().getProperty("reps.tenancy."+part+"-preparation-enabled"));
        assertEquals("false",app.getEnvironment().getProperty("reps.tenancy.id-enforcement-enabled"));
        for(Class<?> type:List.of(UserAdministrationService.class,WorkflowAccessService.class,AccountAccessService.class))
            assertEquals(Path.of("target/classes").toAbsolutePath().normalize(),Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI()).toAbsolutePath().normalize());
        assertTrue(mongo.getDb().getName().matches("reps_a7_activation_[0-9a-f]{32}"));
    }
    void set(String collection,String id,String field,Object value){mongo.getCollection(collection).updateOne(new Document("_id",id),new Document("$set",new Document(field,value)));}
    void unset(String collection,String id,String field){mongo.getCollection(collection).updateOne(new Document("_id",id),new Document("$unset",new Document(field,"")));}
    Document row(String collection,String id){return mongo.getCollection(collection).find(new Document("_id",id)).first();}
    void uniqueSchool(){set("schools","school-B","schoolName","Other School");for(String c:List.of("users","employee","students"))mongo.getCollection(c).updateMany(new Document("tenantSchoolId","school-B"),new Document("$set",new Document("school","Other School")));}
    record Operation(String method,String path,String body){}
    Operation operation(String action,String target){return switch(action){
        case "user-role"->new Operation("PUT","/users/v1/users/"+target+"/roles","[{\"role\":\"GUIDANCE\"}]");
        case "employee-role"->new Operation("PUT","/employees/v1/employees/"+target+"/roles","[{\"role\":\"GUIDANCE\"}]");
        case "enable","disable"->new Operation("PUT","/users/v1/users/"+target+"/enabled","{\"enabled\":"+action.equals("enable")+"}");
        case "user-delete"->new Operation("DELETE","/users/v1/users/"+target,null);
        case "employee-delete"->new Operation("DELETE","/employees/v1/employees/"+target,null);
        case "invite"->new Operation("POST","/accounts/v1/"+target+"/invitation",null);
        default->throw new IllegalArgumentException(action);
    };}
    void deny(String action,String target,String actor)throws Exception{var o=operation(action,target);denied(o.method,o.path,actor,o.body);}
    @ParameterizedTest @ValueSource(strings={"user-role","employee-role","enable","disable","user-delete","employee-delete","invite"})
    void sameNameForeignAccountAndEmployeeCannotBeAdministered(String action)throws Exception{
        assertEquals("school-A",row("users","adminA").getString("tenantSchoolId"));
        assertEquals("school-B",row("users","otherB").getString("tenantSchoolId"));
        assertEquals(row("users","adminA").getString("school"),row("users","otherB").getString("school"));
        deny(action,"otherB","adminA");
    }
    @ParameterizedTest @ValueSource(strings={"user-role","employee-role","enable","disable","user-delete","employee-delete","invite"})
    void sameSchoolRoleStatusAndInvitationOperationsRemainFunctional(String action)throws Exception{
        if(action.equals("enable")){set("users","otherA","enabled",false);set("employee","otherA","archived",true);}
        var o=operation(action,"otherA");success(call(o.method,o.path,"adminA",o.body));
        var user=row("users","otherA");var employee=row("employee","otherA");
        assertNotNull(user);assertNotNull(employee);assertEquals("school-A",user.getString("tenantSchoolId"));assertEquals("school-A",employee.getString("tenantSchoolId"));
        assertEquals("Same School",user.getString("school"));assertEquals("Same School",employee.getString("school"));
        if(action.contains("role")){assertEquals("GUIDANCE",user.getList("roles",Document.class).get(0).getString("role"));assertEquals(user.get("roles"),employee.get("roles"));}
        else if(action.equals("invite"))assertNotNull(user.get("accessTicket"));
        else {assertEquals(action.equals("enable"),user.getBoolean("enabled"));assertEquals(!action.equals("enable"),employee.getBoolean("archived"));}
    }
    @ParameterizedTest @ValueSource(strings={"account-missing","profile-missing","both-missing","account-empty","profile-malformed","unknown-owner","missing-school","missing-label","account-profile-conflict","profile-account-conflict","no-profile","duplicate-profile","duplicate-account"})
    void unsafeTargetEvidenceFailsBeforeEveryAdministrativeWrite(String mode)throws Exception{
        switch(mode){
            case "account-missing"->unset("users","otherA","tenantSchoolId");
            case "profile-missing"->unset("employee","otherA","tenantSchoolId");
            case "both-missing"->{unset("users","otherA","tenantSchoolId");unset("employee","otherA","tenantSchoolId");}
            case "account-empty"->set("users","otherA","tenantSchoolId","");
            case "profile-malformed"->set("employee","otherA","tenantSchoolId"," school-A ");
            case "unknown-owner"->set("users","otherA","tenantSchoolId","missing");
            case "missing-school"->mongo.getCollection("schools").deleteOne(new Document("_id","school-A"));
            case "missing-label"->unset("employee","otherA","school");
            case "account-profile-conflict"->set("users","otherA","tenantSchoolId","school-B");
            case "profile-account-conflict"->set("employee","otherA","tenantSchoolId","school-B");
            case "no-profile"->mongo.getCollection("employee").deleteOne(new Document("_id","otherA"));
            case "duplicate-profile"->{var copy=new Document(row("employee","otherA"));copy.put("_id","duplicate-profile");mongo.getCollection("employee").insertOne(copy);}
            case "duplicate-account"->{var copy=new Document(row("users","otherA"));copy.put("_id","duplicate-account");mongo.getCollection("users").insertOne(copy);}
        }
        // Deleting the actor's School is itself an actor failure; it must still prevent every write.
        for(String action:List.of("user-role","employee-role","enable","disable","user-delete","employee-delete","invite"))deny(action,"otherA","adminA");
    }
    @Test void independentlySupportedUniqueLegacyAdministrationDoesNotAdoptOwnership()throws Exception{
        uniqueSchool();for(String c:List.of("users","employee","students"))mongo.getCollection(c).updateMany(new Document("tenantSchoolId","school-A"),new Document("$unset",new Document("tenantSchoolId","")));
        var o=operation("user-role","otherA");success(call(o.method,o.path,"adminA",o.body));
        o=operation("disable","otherA");success(call(o.method,o.path,"adminA",o.body));
        o=operation("enable","otherA");success(call(o.method,o.path,"adminA",o.body));
        assertFalse(row("users","otherA").containsKey("tenantSchoolId"));assertFalse(row("employee","otherA").containsKey("tenantSchoolId"));
    }
    @Test void userAndEmployeeDirectoriesExcludeForeignRecordsWithoutWrites()throws Exception{
        for(String path:List.of("/users/v1/users","/users/v1/users/TEACHER","/employees/v1/employees","/employees/v1/employees/TEACHER")){
            String before=snapshot();var r=call("GET",path,"adminA",null);success(r);
            assertTrue(r.getResponse().getContentAsString().contains("otherA@example.test"));assertFalse(r.getResponse().getContentAsString().contains("otherB@example.test"));assertEquals(before,snapshot());
        }
        denied("GET","/employees/v1/employees/email/otherB@example.test","adminA",null);
    }
    @ParameterizedTest @ValueSource(strings={"teacherA","guideA","childA"})
    void existingRolesCannotAcquireAccountAdministration(String actor)throws Exception{
        for(String action:List.of("user-role","employee-role","enable","disable","user-delete","employee-delete","invite"))deny(action,"otherA",actor);
    }
    @Test void unsupportedGlobalRoleDoesNotCreateACrossSchoolBypass()throws Exception{
        String before=snapshot();assertEquals(400,call("PUT","/users/v1/users/otherA/roles","adminA","[{\"role\":\"SUPERADMIN\"}]").getResponse().getStatus());assertEquals(before,snapshot());
        set("users","adminA","roles",List.of(new Document("role","ADMIN"),new Document("role","SUPERADMIN")));
        deny("user-role","otherB","adminA");
        var o=operation("user-role","otherA");success(call(o.method,o.path,"adminA",o.body));
        set("users","adminA","roles",List.of(new Document("role","SUPERADMIN")));
        deny("user-role","otherA","adminA");
    }
    @Test void selfProtectionAndStudentRoleRestrictionsRemainIntact()throws Exception{
        deny("user-role","adminA","adminA");deny("disable","adminA","adminA");deny("employee-delete","adminA","adminA");
        String before=snapshot();assertEquals(409,call("PUT","/users/v1/users/childA/roles","adminA","[{\"role\":\"ADMIN\"}]").getResponse().getStatus());assertEquals(before,snapshot());
        success(call("PUT","/users/v1/users/childA/roles","adminA","[{\"role\":\"STUDENT\"}]"));
    }
    @Test void classMutationsValidateBothEmployeeAndStudentOwnership()throws Exception{
        String roster="{\"expectedRosterRevision\":0,\"classToUpdate\":{\"className\":\"Math\",\"classPeriod\":\"1\",\"classRoster\":[\"childA@example.test\"]}}";
        denied("PUT","/employees/v1/updateClass/teacherB@example.test","adminA",roster);
        denied("POST","/employees/v1/deleteClass/teacherB@example.test","adminA",roster);
        denied("PUT","/employees/v1/updateClass/teacherA@example.test","adminA",roster.replace("childA@example.test","childB@example.test"));
        success(call("PUT","/employees/v1/updateClass/teacherA@example.test","adminA",roster));
        assertEquals("school-A",row("employee","teacherA").getString("tenantSchoolId"));
    }
    void lowerStudentEmail(){set("users","childA","username","childa@example.test");set("students","childA","studentEmail","childa@example.test");}
    @Test void studentAccountAndProfileMismatchCannotIssueSetupOrStatus()throws Exception{
        lowerStudentEmail();set("users","childA","tenantSchoolId","school-B");
        denied("GET","/accounts/v1/students/childa@example.test/access","adminA",null);
        for(String route:List.of("setup","invitation"))denied("POST","/accounts/v1/students/childa@example.test/"+route,"adminA","{\"identityVerified\":true,\"privateEmailAllowed\":true}");
        deny("enable","childA","adminA");deny("disable","childA","adminA");
    }
    @Test void legitimateStudentDisableEnableAndSetupPreserveMembership()throws Exception{
        lowerStudentEmail();for(String action:List.of("disable","enable")){var o=operation(action,"childA");success(call(o.method,o.path,"adminA",o.body));}
        success(call("POST","/accounts/v1/students/childa@example.test/setup","adminA","{\"identityVerified\":true,\"privateEmailAllowed\":false}"));
        assertNotNull(row("users","childA").get("accessTicket"));assertEquals("school-A",row("users","childA").getString("tenantSchoolId"));assertEquals("school-A",row("students","childA").getString("tenantSchoolId"));
    }
    @Test void labelAddressedProvisioningAndNewProfilesFailClosedForDuplicateSchools()throws Exception{
        denied("POST","/users/v1/users/create/Same School","adminA",null);
        denied("POST","/employees/v1/employees","adminA","{\"email\":\"new@example.test\",\"firstName\":\"Synthetic\",\"lastName\":\"Staff\"}");
        denied("POST","/student/v1/newStudent","teacherA","{\"studentEmail\":\"newchild@example.test\",\"firstName\":\"Synthetic\",\"lastName\":\"Student\"}");
    }
    @Test void bulkProvisioningPrevalidatesEveryExistingProfileBeforeAnyInsert()throws Exception{
        uniqueSchool();mongo.getCollection("students").insertOne(new Document("_id","newstudent").append("studentEmail","new@example.test").append("school","Same School").append("tenantSchoolId","school-A"));
        set("students","childB","school","Same School");
        denied("POST","/users/v1/users/create/Same School","adminA",null);
        assertNull(mongo.getCollection("users").find(new Document("username","new@example.test")).first());
    }
}
