package com.reps.demogcloud.services;

import com.reps.demogcloud.data.*;
import com.reps.demogcloud.models.assignments.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import java.util.*;
import java.util.function.Predicate;

/** One selection policy for issuing work. Existing cases use their pinned snapshot/ID. */
@Service @RequiredArgsConstructor
public class AssignmentResolver {
    private final AssignmentTemplateRepository templates;
    private final AssignmentTemplateBindingRepository bindings;
    private final SchoolRepository schools;
    private final EmployeeRepository employees;
    private final com.reps.demogcloud.security.models.UserRepository users;

    @org.springframework.beans.factory.annotation.Value("${reps.assignments.custom-authoring-enabled:false}")
    private boolean customAuthoringEnabled;

    private com.reps.demogcloud.services.tenancy.CanonicalWorkflowAccess canonical;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    public void setCanonicalWorkflowAccess(com.reps.demogcloud.services.tenancy.CanonicalWorkflowAccess value){canonical=value;}
    @org.springframework.beans.factory.annotation.Autowired(required=false) private org.springframework.data.mongodb.core.MongoTemplate mongo;
    private CurriculumStore curriculum;

    private synchronized CurriculumStore releases() {
        // MongoTemplate.getDb() can carry a session that expires at transaction end.
        if (org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive())
            return new CurriculumStore(mongo.getDb());
        if (curriculum == null) curriculum = new CurriculumStore(mongo.getDb());
        return curriculum;
    }

    private static String key(String s) { return s==null?"":s.trim().replaceAll("\\s+"," ").toLowerCase(Locale.ROOT); }
    public boolean belongs(AssignmentTemplate t, String school) {
        if(canonical!=null)return canonical.templateOwner(t);
        if(LegacyTemplateIdentity.global(t))return true;
        try{return belongs(t,LegacyTemplateIdentity.reference(schools,null,school));}
        catch(org.springframework.security.access.AccessDeniedException | org.springframework.dao.IncorrectResultSizeDataAccessException denied){return false;}
    }
    /** Existing cases supply their persisted ownership, never just current student membership. */
    public boolean belongs(AssignmentTemplate t, Object record) {
        return canonical!=null?canonical.templateOwner(t):LegacyTemplateIdentity.matches(schools,users,employees,t,record);
    }
    public AssignmentTemplate pinned(String id, Object record) {
        AssignmentTemplate t;
        if (id != null && id.startsWith(CurriculumPackage.PREFIX)) {
            t = releases().pinned(id);
        } else try{t=canonical==null?templates.findById(id).orElseThrow(()->new IllegalArgumentException("The assigned template is unavailable; staff must review this case")):canonical.template(id);}
        catch(org.springframework.security.access.AccessDeniedException unavailable){throw new IllegalArgumentException("The assigned template is unavailable; staff must review this case");}
        boolean owned=record instanceof String label?belongs(t,label):belongs(t,record);
        if (!t.isActive() || !owned) throw new IllegalArgumentException("The assigned template is unavailable; staff must review this case");
        return t;
    }
    AssignmentTemplate activeRecovery(com.reps.demogcloud.models.punishment.Punishment p) {
        if (mongo == null || !CurriculumPackage.CATEGORIES.contains(p.getInfractionName())
                || !java.util.Set.of("1","2","3").contains(p.getInfractionLevel())) return null;
        var t = releases().active(p.getInfractionName(), Integer.parseInt(p.getInfractionLevel()));
        return t != null && isRepsDefault(t) && belongs(t,p) ? t : null;
    }

    private AssignmentTemplate unique(List<AssignmentTemplate> matches) {
        if(matches.size()!=1) throw new IllegalArgumentException("Multiple applicable assignment templates require staff review");
        return matches.get(0);
    }
    /** Only for new selections/bindings; never derives an existing case or template owner. */
    private com.reps.demogcloud.models.school.School selectionSchool(String teacher,String school) {
        var account=users.findByUsernameIgnoreCase(teacher.trim());var employee=employees.findByEmailIgnoreCase(teacher.trim());
        if(account==null || !account.isEnabled() || account.isPasswordSetupRequired() || employee==null || employee.isArchived()
                || !key(teacher).equals(key(account.getUsername())) || !key(teacher).equals(key(employee.getEmail()))
                || !LegacySchoolIdentity.matches(schools,account,employee))throw new IllegalArgumentException("Verified template-selection staff required");
        var target=LegacyTemplateIdentity.reference(schools,account.getTenantSchoolId(),school==null?account.getSchool():school);
        if(!LegacySchoolIdentity.matches(schools,target,account,employee))throw new IllegalArgumentException("Template selection school mismatch");
        return target;
    }
    String schoolReferenceForTeacher(String teacher) { return selectionSchool(teacher,null).getSchoolIdNumber(); }
    public AssignmentTemplate resolve(String teacher, String school, String infraction, int level) {
        if(key(teacher).isEmpty() || key(school).isEmpty() || key(infraction).isEmpty() || level<1)
            throw new IllegalArgumentException("Assignment selection requires teacher, school, infraction and level");
        Object target=null;
        if(canonical==null)target=selectionSchool(teacher,school);
        else canonical.employee(teacher);
        final Object targetSchool=target;
        if (customAuthoringEnabled && level != 4) {
            var override = resolveOverride(teacher, school, infraction, level, targetSchool);
            if (override != null) return override;
        }
        // Read-side compatibility: Java defaults cover absent legacy active/scope fields.
        var candidates=(canonical==null?templates.findAll():canonicalTemplates()).stream().filter(t -> t.isActive() && t.getLevel()==level
                && key(t.getInfractionName()).equals(key(infraction)) && (canonical!=null?belongs(t,school):belongs(t,targetSchool))).toList();
        if (customAuthoringEnabled && level != 4) {
            var schoolDefaults=candidates.stream().filter(t -> t.getScope()==AssignmentTemplate.Scope.SCHOOL_DEFAULT).toList();
            if(!schoolDefaults.isEmpty()) return unique(schoolDefaults);
        }
        if (mongo != null && CurriculumPackage.CATEGORIES.contains(infraction)) {
            var released = releases().active(infraction, level);
            if (released != null) return released;
        }
        var defaults=candidates.stream().filter(AssignmentResolver::isRepsDefault).toList();
        if(!defaults.isEmpty()) return unique(defaults);
        throw new IllegalArgumentException("No applicable assignment template; staff must review template status, ownership and bindings");
    }

    static boolean isRepsDefault(AssignmentTemplate template) {
        return template.getScope() == AssignmentTemplate.Scope.SYSTEM_DEFAULT && template.isCreatedBySystem()
                && key(template.getSchoolId()).isEmpty() && key(template.getCreatedByUserId()).isEmpty();
    }

    private AssignmentTemplate resolveOverride(String teacher, String school, String infraction, int level, Object targetSchool) {
        Predicate<AssignmentTemplateBinding> match=b -> b.isActive() && key(b.getInfractionName()).equals(key(infraction)) && b.getLevel()==level;
        if(canonical!=null){
            var legacy=org.springframework.data.mongodb.core.query.Query.query(org.springframework.data.mongodb.core.query.Criteria.where("tenantSchoolId").exists(false).and("teacherEmail").regex(com.reps.demogcloud.services.tenancy.CanonicalWorkflowAccess.exact(teacher)).and("active").ne(false));
            if(mongo.find(legacy,AssignmentTemplateBinding.class).stream().anyMatch(match))throw new IllegalArgumentException("Legacy assignment binding needs reviewed ownership before selection");
        }
        var allBindings=canonical==null?bindings.findAll():mongo.find(canonical.query(),AssignmentTemplateBinding.class);
        var teacherBindings=allBindings.stream().filter(match).filter(b -> key(b.getTeacherEmail()).equals(key(teacher))).toList();
        var schoolBindings=allBindings.stream().filter(match).filter(b -> key(b.getTeacherEmail()).isEmpty() && (canonical!=null?canonical.owns(b):bindingSchool(b,targetSchool))).toList();
        var selected=!teacherBindings.isEmpty()?teacherBindings:schoolBindings;
        if(!selected.isEmpty()) {
            var ids=selected.stream().map(AssignmentTemplateBinding::getAssignmentTemplateId).distinct().toList();
            if(ids.size()!=1) throw new IllegalArgumentException("Conflicting active assignment bindings require staff review");
            for(var b:selected) if(!(canonical!=null?canonical.owns(b):bindingSchool(b,targetSchool)))
                throw new IllegalArgumentException("Assignment binding school mismatch");
            var t=pinned(ids.get(0),canonical!=null?school:targetSchool);
            if(!key(t.getInfractionName()).equals(key(infraction)) || t.getLevel()!=level)
                throw new IllegalArgumentException("Assignment binding infraction/level mismatch");
            if(!t.isCreatedBySystem() && !key(t.getCreatedByUserId()).equals(key(teacher))
                    && t.getVisibility()!=AssignmentTemplate.Visibility.SCHOOL && t.getScope()!=AssignmentTemplate.Scope.SCHOOL_DEFAULT)
                throw new IllegalArgumentException("Assignment binding is not shared with this teacher");
            return t;
        }
        return null;
    }
    private boolean bindingSchool(AssignmentTemplateBinding binding,Object school){
        try{return LegacySchoolIdentity.matches(schools,school,LegacyTemplateIdentity.reference(schools,binding.getTenantSchoolId(),binding.getSchoolId()));}
        catch(org.springframework.security.access.AccessDeniedException | org.springframework.dao.IncorrectResultSizeDataAccessException denied){return false;}
    }
    private List<AssignmentTemplate> canonicalTemplates(){
        var global=new org.springframework.data.mongodb.core.query.Criteria().andOperator(org.springframework.data.mongodb.core.query.Criteria.where("tenantSchoolId").exists(false),org.springframework.data.mongodb.core.query.Criteria.where("createdBySystem").is(true),org.springframework.data.mongodb.core.query.Criteria.where("scope").is("SYSTEM_DEFAULT"));
        return mongo.find(org.springframework.data.mongodb.core.query.Query.query(new org.springframework.data.mongodb.core.query.Criteria().orOperator(org.springframework.data.mongodb.core.query.Criteria.where("tenantSchoolId").is(canonical.tenant()),global)),AssignmentTemplate.class).stream().filter(canonical::templateOwner).toList();
    }

}
