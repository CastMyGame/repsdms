package com.reps.demogcloud.services.tenancy;

import com.reps.demogcloud.services.*;
import com.reps.demogcloud.models.assignments.AssignmentTemplate;
import org.bson.Document;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.*;
import org.springframework.core.env.MapPropertySource;
import org.springframework.test.context.ContextConfiguration;
import java.nio.file.Path;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** Real application/repositories, with every canonical adapter explicitly absent. Providers stay intercepted. */
@ContextConfiguration(initializers=LegacyTemplateWorkflowMongoTest.LegacyBootstrap.class,inheritInitializers=false)
class LegacyTemplateWorkflowMongoTest extends CanonicalAcceptanceFixture {
    public static class LegacyBootstrap implements ApplicationContextInitializer<ConfigurableApplicationContext> {
        public void initialize(ConfigurableApplicationContext context) {
            IsolatedCanonicalBootstrap.prepare();
            var properties=new HashMap<String,Object>(IsolatedCanonicalBootstrap.PROPERTIES);
            for(String part:List.of("core","domain","currency","email"))properties.put("reps.tenancy."+part+"-preparation-enabled","false");
            properties.put("reps.tenancy.isolated-test-activation","false");
            properties.put("reps.tenancy.id-enforcement-enabled","false");
            context.getEnvironment().setActiveProfiles("tenant-isolated-verification");
            context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("isolated-legacy-template",properties));
        }
    }
    @BeforeEach void assertLegacyMode()throws Exception {
        assertNull(app.getBean(WorkflowAccessService.class).canonical());
        for(Class<?> type:List.of(CanonicalWorkflowAccess.class,CanonicalCoreWorkflows.class,CanonicalDomainAccess.class,HistoricalCaseAccess.class))assertTrue(app.getBeansOfType(type).isEmpty());
        for(String part:List.of("core","domain","currency","email"))assertEquals("false",app.getEnvironment().getProperty("reps.tenancy."+part+"-preparation-enabled"));
        assertEquals("false",app.getEnvironment().getProperty("reps.tenancy.id-enforcement-enabled"));
        for(Class<?> type:List.of(WorkflowAccessService.class,UserContextService.class,AssignmentResolver.class))
            assertEquals(Path.of("target/classes").toAbsolutePath().normalize(),Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI()).toAbsolutePath().normalize());
        assertTrue(mongo.getDb().getName().matches("reps_a7_activation_[0-9a-f]{32}"));
    }
    void set(String collection,String id,String field,Object value){mongo.getCollection(collection).updateOne(new Document("_id",id),new Document("$set",new Document(field,value)));}
    void unset(String collection,String id,String field){mongo.getCollection(collection).updateOne(new Document("_id",id),new Document("$unset",new Document(field,"")));}
    void uniqueSchool(){set("schools","school-B","schoolName","Other School");}
    void readUnchanged(String path,String actor)throws Exception{String before=snapshot();success(call("GET",path,actor,null));assertEquals(before,snapshot(),"Read changed persistence");}
    void rejected(String method,String path,String actor,String body)throws Exception{
        String before=snapshot();var r=call(method,path,actor,body);
        assertTrue(Set.of(400,401,403,404,409,503).contains(r.getResponse().getStatus()),"Unexpected response: "+r.getResponse().getStatus());
        assertEquals(before,snapshot(),"Rejected operation changed persistence");
    }

    @ParameterizedTest @ValueSource(strings={"teacherA","adminA"})
    void duplicateLabelsDoNotAuthorizeForeignTemplateDetailUpdateDeleteOrBinding(String actor)throws Exception{
        denied("GET","/assignments/v1/templates/owned-template-B",actor,null);
        denied("PUT","/assignments/v1/templates/owned-template-B",actor,"{\"infractionName\":\"Changed\",\"level\":1}");
        denied("DELETE","/assignments/v1/templates/owned-template-B",actor,null);
        denied("GET","/assignments/v1/bindings/by-template/owned-template-B",actor,null);
        denied("POST","/assignments/v1/bindings/teacher-default",actor,"{\"teacherEmail\":\""+actor+"@example.test\",\"schoolId\":\"school-A\",\"infractionName\":\"Dress Code\",\"level\":1,\"assignmentTemplateId\":\"owned-template-B\"}");
    }
    @ParameterizedTest @ValueSource(strings={"/templates","/templates/search","/templates/by-infraction?infractionName=Dress%20Code&level=1"})
    void listsAndSearchReturnOwnedTemplatesWithoutWrites(String path)throws Exception{
        String before=snapshot();var r=call("GET","/assignments/v1"+path,"adminA",null);success(r);
        assertTrue(r.getResponse().getContentAsString().contains("owned-template-A"));
        assertFalse(r.getResponse().getContentAsString().contains("owned-template-B"));assertEquals(before,snapshot());
    }
    @ParameterizedTest @ValueSource(strings={"missing-all","ambiguous-label","missing-school","malformed-owner","empty-owner","conflicting-label","conflicting-id","id-label-collision","conflicting-creator","missing-creator","creator-profile-conflict","forged-global"})
    void invalidTemplateEvidenceFailsClosedWithoutWrites(String mode)throws Exception{
        String id="owned-template-A";
        switch(mode){
            case "missing-all"->{unset("assignment_templates",id,"tenantSchoolId");unset("assignment_templates",id,"schoolId");}
            case "ambiguous-label"->{unset("assignment_templates",id,"tenantSchoolId");set("assignment_templates",id,"schoolId","Same School");}
            case "missing-school"->set("assignment_templates",id,"tenantSchoolId","unknown");
            case "malformed-owner"->set("assignment_templates",id,"tenantSchoolId"," school-A ");
            case "empty-owner"->set("assignment_templates",id,"tenantSchoolId","");
            case "conflicting-label"->set("assignment_templates",id,"schoolId","Other School");
            case "conflicting-id"->set("assignment_templates",id,"schoolId","school-B");
            case "id-label-collision"->{
                set("schools","school-A","schoolName","school-B");
                for(String collection:List.of("users","employee","students"))mongo.getCollection(collection).updateMany(new Document("tenantSchoolId","school-A"),new Document("$set",new Document("school","school-B")));
                set("assignment_templates",id,"schoolId","school-B");
            }
            case "conflicting-creator"->set("assignment_templates",id,"createdByUserId","teacherB@example.test");
            case "missing-creator"->set("assignment_templates",id,"createdByUserId","missing@example.test");
            case "creator-profile-conflict"->set("employee","teacherA","tenantSchoolId","school-B");
            case "forged-global"->{set("assignment_templates",id,"createdBySystem",true);set("assignment_templates",id,"scope","SYSTEM_DEFAULT");unset("assignment_templates",id,"createdByUserId");}
        }
        denied("GET","/assignments/v1/templates/"+id,"adminA",null);
        denied("PUT","/assignments/v1/templates/"+id,"adminA","{\"level\":1}");
        denied("DELETE","/assignments/v1/templates/"+id,"adminA",null);
        String before=snapshot();var r=call("GET","/assignments/v1/templates","adminA",null);success(r);assertFalse(r.getResponse().getContentAsString().contains(id));assertEquals(before,snapshot());
    }
    @Test void sameSchoolRolesPrivateVisibilityAndOwnerMutationsRemainFunctional()throws Exception{
        readUnchanged("/assignments/v1/templates/owned-template-A","teacherA");
        readUnchanged("/assignments/v1/templates/owned-template-A","adminA");
        set("assignment_templates","owned-template-A","visibility","PRIVATE");
        denied("GET","/assignments/v1/templates/owned-template-A","otherA",null);
        denied("PUT","/assignments/v1/templates/owned-template-A","otherA","{\"level\":1}");
        denied("GET","/assignments/v1/templates/owned-template-A","childA",null);
        success(call("PUT","/assignments/v1/templates/owned-template-A","teacherA","{\"infractionName\":\"Dress Code\",\"level\":1,\"questions\":[]}"));
        assertEquals("school-A",mongo.getCollection("assignment_templates").find(new Document("_id","owned-template-A")).first().getString("tenantSchoolId"));
        // Existing repository policy never hard-deletes a canonically owned record in legacy mode.
        String before=snapshot();assertEquals(409,call("DELETE","/assignments/v1/templates/owned-template-A","adminA",null).getResponse().getStatus());assertEquals(before,snapshot());
        uniqueSchool();unset("assignment_templates","owned-template-A","tenantSchoolId");set("assignment_templates","owned-template-A","schoolId","Same School");
        success(call("DELETE","/assignments/v1/templates/owned-template-A","adminA",null));
        assertNull(mongo.getCollection("assignment_templates").find(new Document("_id","owned-template-A")).first());
    }
    @Test void newTemplatesUseExistingSchoolReferenceWithoutCanonicalAdoption()throws Exception{
        var r=call("POST","/assignments/v1/templates","teacherA","{\"infractionName\":\"Dress Code\",\"level\":1}");success(r);
        String id=app.getBean(com.fasterxml.jackson.databind.ObjectMapper.class).readTree(r.getResponse().getContentAsString()).get("id").asText();
        var row=mongo.findById(id,AssignmentTemplate.class);assertNotNull(row);assertEquals("school-A",row.getSchoolId());assertNull(row.getTenantSchoolId());
        readUnchanged("/assignments/v1/templates/"+id,"teacherA");denied("GET","/assignments/v1/templates/"+id,"adminB",null);
    }
    @Test void independentlySupportedUniqueLegacyTemplateRemainsReadableWithoutAdoption()throws Exception{
        uniqueSchool();unset("assignment_templates","owned-template-A","tenantSchoolId");set("assignment_templates","owned-template-A","schoolId","Same School");
        for(String collection:List.of("users","employee","students"))mongo.getCollection(collection).updateMany(new Document("tenantSchoolId","school-A"),new Document("$unset",new Document("tenantSchoolId","")));
        readUnchanged("/assignments/v1/templates/owned-template-A","teacherA");readUnchanged("/student/v1/email/childA@example.test","teacherA");
        assertFalse(mongo.getCollection("assignment_templates").find(new Document("_id","owned-template-A")).first().containsKey("tenantSchoolId"));
    }
    @Test void globalSystemTemplateIsReadableButNeverWritable()throws Exception{
        var t=new AssignmentTemplate();t.setId("global");t.setCreatedBySystem(true);t.setScope(AssignmentTemplate.Scope.SYSTEM_DEFAULT);mongo.insert(t);
        readUnchanged("/assignments/v1/templates/global","teacherA");readUnchanged("/assignments/v1/templates/global","adminB");
        denied("PUT","/assignments/v1/templates/global","adminA","{}");denied("DELETE","/assignments/v1/templates/global","adminA",null);
    }
    @ParameterizedTest @ValueSource(strings={"/templates/for-punishment/PUNISHMENTA","/PUNISHMENTA/assignment-template","/by-punishment/PUNISHMENTA","/cases/PUNISHMENTA"})
    void inheritedCaseTemplatePathsEnforceStoredOwnership(String route)throws Exception{
        readUnchanged("/assignments/v1"+route,"childA");
        denied("GET","/assignments/v1"+route,"childB",null);
        set("Punishments","PUNISHMENTA","assignmentTemplateId","owned-template-B");
        String before=snapshot();var r=call("GET","/assignments/v1"+route,"childA",null);
        if(route.startsWith("/cases/")){success(r);assertFalse(r.getResponse().getContentAsString().contains("owned-template-B"));assertTrue(r.getResponse().getContentAsString().contains("\"available\":false"));}
        else assertTrue(Set.of(400,403,409).contains(r.getResponse().getStatus()));
        assertEquals(before,snapshot());
    }
    @Test void bindingSelectionAndExplicitApplicationRejectForeignTemplateWithoutWrites()throws Exception{
        String binding="{\"teacherEmail\":\"teacherA@example.test\",\"infractionName\":\"Dress Code\",\"level\":1,\"assignmentTemplateId\":\"owned-template-A\"}";
        success(call("POST","/assignments/v1/bindings/teacher-default","teacherA",binding));
        var listing=call("GET","/assignments/v1/bindings/by-template/owned-template-A","teacherA",null);success(listing);assertTrue(listing.getResponse().getContentAsString().contains("teacherA@example.test"));
        var service=app.getBean(AssignmentService.class);String before=snapshot();
        assertEquals("owned-template-A",service.resolveForCase("teacherA@example.test","Same School","Dress Code",1).getId());assertEquals(before,snapshot());
        denied("PUT","/assignments/v1/cases/PUNISHMENTA/bind","adminA","{\"version\":0,\"actionId\":\"foreign-template-01\",\"templateId\":\"owned-template-B\",\"confirmRestart\":true}");
        mongo.getCollection("assignment_template_bindings").updateMany(new Document(),new Document("$set",new Document("assignmentTemplateId","owned-template-B")));
        before=snapshot();assertThrows(IllegalArgumentException.class,()->service.resolveForCase("teacherA@example.test","Same School","Dress Code",1));assertEquals(before,snapshot());
    }
    @Test void foreignPinnedSnapshotCannotBypassCaseOrSaveAuthorization()throws Exception{
        var template=mongo.findById("owned-template-B",AssignmentTemplate.class);
        var work=com.reps.demogcloud.models.assignments.AssignmentWork.assigned(template);
        set("Punishments","PUNISHMENTA","assignmentWork",mongo.getConverter().convertToMongoType(work));
        denied("GET","/assignments/v1/cases/PUNISHMENTA","childA",null);
        denied("PUT","/assignments/v1/cases/PUNISHMENTA/save","childA","{\"version\":0,\"actionId\":\"foreign-snapshot-save\",\"answers\":{}}");
    }
    @ParameterizedTest @ValueSource(strings={"/student/v1/email/childA@example.test","/punish/v1/PUNISHMENTA","/officeReferral/v1/id/OFFICEA","/tracked-behaviors/v1/student/childA@example.test/timeline"})
    void legacyStudentAndDomainReadsRetainIdentityAndPersistence(String path)throws Exception{
        readUnchanged(path,"adminA");denied("GET",path,"adminB",null);
    }
    @Test void guidanceListsAndNotesRemainScopedWithoutReadSideEffects()throws Exception{
        String before=snapshot();var r=call("GET","/guidance/v1/referrals","guideA",null);success(r);
        assertTrue(r.getResponse().getContentAsString().contains("GUIDANCEA"));assertFalse(r.getResponse().getContentAsString().contains("GUIDANCEB"));assertEquals(before,snapshot());
        denied("PUT","/guidance/v1/guidance/notes/GUIDANCEA","guideB","{\"event\":\"Follow up\",\"content\":\"Denied\"}");
    }
    @Test void uniqueSchoolLegacyCreationUsesRealCaseGuidanceBehaviorAndOfficeServices()throws Exception{
        uniqueSchool();String id=createCase("teacherA","Dress Code",0,UUID.randomUUID().toString());
        readUnchanged("/assignments/v1/cases/"+id,"childA");
        assertNotNull(createGuidance());
        String event="[{\"studentEmail\":\"childA@example.test\",\"behaviorCode\":\"PHONE_OUT\",\"consequenceCode\":\"WARNING\"}]";
        denied("POST","/tracked-behaviors/v1/save","otherA",event);success(call("POST","/tracked-behaviors/v1/save","teacherA",event));
        String office="[{\"studentEmail\":\"childA@example.test\",\"referralDescription\":[\"Synthetic facts\"],\"referralCode\":{\"codeKey\":1,\"codeName\":\"Synthetic offense\"}}]";
        denied("POST","/officeReferral/v1/startPunish/adminReferral","teacherB",office);
        success(call("POST","/officeReferral/v1/startPunish/adminReferral","teacherA",office));
    }
    @Test void legacyRelationshipsAndHistoricalOwnershipNeverFollowStudentTransfer()throws Exception{
        denied("GET","/student/v1/email/childA@example.test","otherA",null);
        set("employee","teacherA","classes",List.of());
        denied("GET","/student/v1/email/childA@example.test","teacherA",null);
        readUnchanged("/punish/v1/PUNISHMENTA","teacherA"); // same-owner recorded author, not current roster
        set("students","childA","tenantSchoolId","school-B");
        denied("GET","/punish/v1/PUNISHMENTA","teacherA",null);denied("GET","/punish/v1/PUNISHMENTA","adminB",null);
        String before=snapshot();var list=call("GET","/history/v1/cases","teacherA",null);success(list);assertTrue(list.getResponse().getContentAsString().contains("\"available\":false"));
        rejected("GET","/history/v1/cases/punishment/PUNISHMENTA","teacherA",null);assertEquals(before,snapshot());
    }
    @ParameterizedTest @ValueSource(strings={"detentionList","issList"})
    void legacyReportingRequiresUniqueLabelAndExcludesForeignHistoricalCases(String report)throws Exception{
        String path="/student/v1/"+report+"/Same School";denied("GET",path,"teacherA",null);uniqueSchool();
        var utils=app.getBean(com.reps.demogcloud.utils.StudentUtils.class);var today=java.time.LocalDate.now();var day=today.minusDays(1);int days=report.equals("issList")?2:1;
        while(utils.getWorkDaysBetweenTwoDates(day,today)!=days)day=day.minusDays(1);
        set("Punishments","PUNISHMENTA","timeCreated",Date.from(today.atStartOfDay(java.time.ZoneId.systemDefault()).toInstant()));
        for(String owner:List.of("A","B"))mongo.getCollection("Punishments").insertOne(new Document("_id","report-"+owner).append("tenantSchoolId","school-"+owner).append("school","Same School").append("studentEmail","childA@example.test").append("teacherEmail","teacher"+owner+"@example.test").append("status","OPEN").append("archived",false).append("timeCreated",Date.from(day.atStartOfDay(java.time.ZoneId.systemDefault()).toInstant())));
        String before=snapshot();var r=call("GET",path,"teacherA",null);success(r);assertTrue(r.getResponse().getContentAsString().contains("report-A"));assertFalse(r.getResponse().getContentAsString().contains("report-B"));assertEquals(before,snapshot());
    }
}
