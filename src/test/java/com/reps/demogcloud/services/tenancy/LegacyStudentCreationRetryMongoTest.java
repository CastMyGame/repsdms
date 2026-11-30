package com.reps.demogcloud.services.tenancy;

import com.fasterxml.jackson.databind.JsonNode;
import com.reps.demogcloud.services.*;
import com.reps.demogcloud.services.student.StudentMutationService;
import org.bson.Document;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.context.ContextConfiguration;
import java.nio.file.Path;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** Real application security, controllers, repositories and synthetic legacy-only records. */
@ContextConfiguration(initializers=LegacyTemplateWorkflowMongoTest.LegacyBootstrap.class,inheritInitializers=false)
class LegacyStudentCreationRetryMongoTest extends CanonicalAcceptanceFixture {
    static final String SINGLE="/student/v1/newStudent", BULK="/student/v1/addStudents";
    @BeforeEach void legacyOnly()throws Exception {
        assertNull(app.getBean(WorkflowAccessService.class).canonical());
        for(Class<?> type:List.of(CanonicalWorkflowAccess.class,CanonicalDomainAccess.class,CanonicalCoreWorkflows.class))assertTrue(app.getBeansOfType(type).isEmpty());
        for(String part:List.of("core","domain","currency","email"))assertEquals("false",app.getEnvironment().getProperty("reps.tenancy."+part+"-preparation-enabled"));
        assertEquals("false",app.getEnvironment().getProperty("reps.tenancy.id-enforcement-enabled"));
        for(Class<?> type:List.of(StudentMutationService.class,UserAdministrationService.class,WorkflowAccessService.class))
            assertEquals(Path.of("target/classes").toAbsolutePath().normalize(),Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI()).toAbsolutePath().normalize());
        for(String id:List.of("childA","childB")){
            set("students",id,"parentEmail","private-guardian-"+id+"@example.test");set("students",id,"address","PRIVATE-ADDRESS-"+id);
            set("students",id,"currency",871);set("students",id,"parentPhoneNumber","PRIVATE-PHONE-"+id);
            set("students",id,"notesArray",List.of(new Document("event","PRIVATE-NOTE-"+id).append("content","PRIVATE-CONTENT-"+id)));
        }
    }
    void set(String c,String id,String field,Object value){mongo.getCollection(c).updateOne(new Document("_id",id),new Document("$set",new Document(field,value)));}
    void unset(String c,String id,String field){mongo.getCollection(c).updateOne(new Document("_id",id),new Document("$unset",new Document(field,"")));}
    Document row(String c,String id){return mongo.getCollection(c).find(new Document("_id",id)).first();}
    void uniqueSchool(){
        set("schools","school-B","schoolName","Other School");
        for(String c:List.of("users","employee","students"))mongo.getCollection(c).updateMany(new Document("tenantSchoolId","school-B"),new Document("$set",new Document("school","Other School")));
    }
    String request(String id)throws Exception {var s=row("students",id);return json(Map.of("studentEmail",s.getString("studentEmail"),"firstName",s.getString("firstName"),"lastName",s.getString("lastName"),"school","Same School"));}
    String newRequest(String alias)throws Exception {return json(Map.of("studentEmail",alias+"@example.test","firstName","Synthetic","lastName","New student","school","Same School","currency",9999,"studentIdNumber","forged-id"));}
    String body(String path,String value){return path.equals(BULK)?"["+value+"]":value;}
    JsonNode parse(String value)throws Exception{return app.getBean(com.fasterxml.jackson.databind.ObjectMapper.class).readTree(value);}
    JsonNode student(String response,String path)throws Exception{var result=parse(response);return (path.equals(BULK)?result.get(0):result).get("student");}
    void noPrivateData(String response,String id){
        for(String marker:List.of("private-guardian-"+id,"PRIVATE-ADDRESS-"+id,"PRIVATE-PHONE-"+id,"PRIVATE-NOTE-"+id,"PRIVATE-CONTENT-"+id))assertFalse(response.contains(marker),"Private field disclosed");
    }
    void deniedRetry(String path,String actor,String payload,String id)throws Exception {
        String before=snapshot();int sends=org.mockito.Mockito.mockingDetails(smtp).getInvocations().size();var r=call("POST",path,actor,payload);
        assertTrue(Set.of(401,403).contains(r.getResponse().getStatus()),"Expected authorization denial, got "+r.getResponse().getStatus());
        String response=r.getResponse().getContentAsString();noPrivateData(response,id);
        assertFalse(response.contains(id));assertFalse(response.contains(row("students",id).getString("studentEmail")));
        assertEquals(before,snapshot(),"Denied retry mutated profiles/accounts/rosters/balances or related records");
        assertEquals(sends,org.mockito.Mockito.mockingDetails(smtp).getInvocations().size());
    }
    @ParameterizedTest @ValueSource(strings={SINGLE,BULK})
    void staleLabelCannotExposeForeignProfile(String path)throws Exception {
        uniqueSchool();set("students","childB","school","Same School");
        deniedRetry(path,"adminA",body(path,request("childB")),"childB");
    }
    @ParameterizedTest @ValueSource(strings={SINGLE,BULK})
    void duplicateSchoolLabelsDoNotAuthorizeForeignStudent(String path)throws Exception {
        deniedRetry(path,"teacherA",body(path,request("childB")),"childB");
    }
    @ParameterizedTest @ValueSource(strings={"empty-owner","malformed-owner","unknown-owner","foreign-owner","account-conflict","account-empty","account-unknown","duplicate-profile","duplicate-account","ambiguous-unbound","missing-school"})
    void unresolvedOwnershipCannotBeReused(String mode)throws Exception {
        uniqueSchool();
        switch(mode){
            case "empty-owner"->set("students","childA","tenantSchoolId","");
            case "malformed-owner"->set("students","childA","tenantSchoolId"," school-A ");
            case "unknown-owner"->set("students","childA","tenantSchoolId","unknown");
            case "foreign-owner"->set("students","childA","tenantSchoolId","school-B");
            case "account-conflict"->set("users","childA","tenantSchoolId","school-B");
            case "account-empty"->set("users","childA","tenantSchoolId","");
            case "account-unknown"->set("users","childA","tenantSchoolId","unknown");
            case "duplicate-profile"->{var d=new Document(row("students","childA"));d.put("_id","duplicate-profile");mongo.getCollection("students").insertOne(d);}
            case "duplicate-account"->{var d=new Document(row("users","childA"));d.put("_id","duplicate-account");mongo.getCollection("users").insertOne(d);}
            case "ambiguous-unbound"->{set("schools","school-B","schoolName","Same School");unset("students","childA","tenantSchoolId");}
            case "missing-school"->mongo.getCollection("schools").deleteOne(new Document("_id","school-A"));
        }
        for(String path:List.of(SINGLE,BULK))deniedRetry(path,"teacherA",body(path,request("childA")),"childA");
    }
    @ParameterizedTest @ValueSource(strings={"adminA","teacherA"})
    void independentlyAuthorizedSameSchoolRetryPreservesProfileWithoutDuplicateCreation(String actor)throws Exception {
        uniqueSchool();for(String path:List.of(SINGLE,BULK)){
            String before=snapshot();var r=call("POST",path,actor,body(path,request("childA")));success(r);var returned=student(r.getResponse().getContentAsString(),path);
            assertEquals("childA",returned.get("studentIdNumber").asText());assertEquals(871,returned.get("currency").asInt());assertEquals(before,snapshot());
        }
    }
    @Test void uniqueSchoolUnboundLegacyRetryDoesNotAdoptOwners()throws Exception {
        uniqueSchool();for(String c:List.of("users","employee","students"))mongo.getCollection(c).updateMany(new Document("tenantSchoolId","school-A"),new Document("$unset",new Document("tenantSchoolId","")));
        String before=snapshot();success(call("POST",SINGLE,"teacherA",request("childA")));assertEquals(before,snapshot());assertFalse(row("students","childA").containsKey("tenantSchoolId"));
    }
    @ParameterizedTest @ValueSource(strings={SINGLE,BULK})
    void unrelatedSameSchoolTeacherGetsEnrollmentIdentityWithoutPrivateProfile(String path)throws Exception {
        uniqueSchool();String before=snapshot();var r=call("POST",path,"otherA",body(path,request("childA")));success(r);
        String response=r.getResponse().getContentAsString();noPrivateData(response,"childA");var view=student(response,path);
        assertEquals("childA",view.get("studentIdNumber").asText());assertEquals("childA@example.test",view.get("studentEmail").asText());
        for(String field:List.of("currency","points","notesArray","parentEmail","address","parentPhoneNumber","spotters","guidanceEmail","adminEmail"))assertTrue(view.path(field).isNull()||view.path(field).isMissingNode(),"Non-directory field exposed: "+field);
        assertEquals(before,snapshot());
    }
    @Test void unsafeBulkRetryIsPrevalidatedBeforeEarlierNewStudentWrites()throws Exception {
        uniqueSchool();set("students","childB","school","Same School");
        deniedRetry(BULK,"teacherA","["+newRequest("new-before-denial")+","+request("childB")+"]","childB");
        assertNull(mongo.getCollection("users").find(new Document("username","new-before-denial@example.test")).first());
    }
    @Test void newCreationAndSubsequentRetryKeepOneStudentAndAccount()throws Exception {
        uniqueSchool();String roster=row("employee","teacherA").toJson();long accounts=mongo.getCollection("users").countDocuments(),students=mongo.getCollection("students").countDocuments();
        var r=call("POST",SINGLE,"teacherA",newRequest("new-safe"));assertEquals(201,r.getResponse().getStatus());var created=student(r.getResponse().getContentAsString(),SINGLE);
        String id=created.get("studentIdNumber").asText();assertNotEquals("forged-id",id);assertEquals(0,created.get("currency").asInt());assertEquals(accounts+1,mongo.getCollection("users").countDocuments());assertEquals(students+1,mongo.getCollection("students").countDocuments());
        String before=snapshot();r=call("POST",SINGLE,"teacherA",newRequest("new-safe"));success(r);assertEquals(id,student(r.getResponse().getContentAsString(),SINGLE).get("studentIdNumber").asText());assertEquals(before,snapshot());assertEquals(roster,row("employee","teacherA").toJson());
        assertFalse(row("students",id).containsKey("tenantSchoolId"));
    }
    @Test void minimalRetryCanBeEnrolledThroughExistingRosterContract()throws Exception {
        uniqueSchool();success(call("POST",SINGLE,"otherA",request("childA")));
        String payload="{\"expectedRosterRevision\":0,\"createOnly\":true,\"classToUpdate\":{\"className\":\"Synthetic\",\"classPeriod\":\"1\",\"classRoster\":[\"childA@example.test\"]}}";
        success(call("PUT","/employees/v1/updateClass/otherA@example.test","otherA",payload));
        String before=snapshot();var r=call("POST",SINGLE,"otherA",request("childA"));success(r);assertEquals(871,student(r.getResponse().getContentAsString(),SINGLE).get("currency").asInt());assertEquals(before,snapshot());
        assertEquals(List.of("childa@example.test"),row("employee","otherA").getList("classes",Document.class).get(0).get("classRoster"));
    }
    @Test void validMixedBulkRetryRemainsCompatible()throws Exception {
        uniqueSchool();String payload="["+request("childA")+","+newRequest("bulk-safe")+"]";
        var r=call("POST",BULK,"teacherA",payload);assertEquals(202,r.getResponse().getStatus());assertEquals(2,parse(r.getResponse().getContentAsString()).size());
        String before=snapshot();success(call("POST",BULK,"teacherA",payload));assertEquals(before,snapshot());
    }
    @ParameterizedTest @ValueSource(strings={SINGLE,BULK})
    void studentAndAnonymousActorsCannotReuseProfiles(String path)throws Exception {
        uniqueSchool();for(String actor:Arrays.asList("childA",null))deniedRetry(path,actor,body(path,request("childB")),"childB");
    }
    @ParameterizedTest @ValueSource(strings={"archived","different-name"})
    void existingConflictBehaviorPreservesRecords(String mode)throws Exception {
        uniqueSchool();String payload=request("childA");if(mode.equals("archived"))set("students","childA","archived",true);else set("students","childA","firstName","Changed");
        String before=snapshot();var r=call("POST",SINGLE,"adminA",payload);assertEquals(409,r.getResponse().getStatus());noPrivateData(r.getResponse().getContentAsString(),"childA");assertEquals(before,snapshot());
    }
}
