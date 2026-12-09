// Adds only the synthetic fixtures needed for the local Academic Concern and Level 2 checks.
if (db.getName() !== "reps_daily_mvp_local" ||
    !db.getMongo().getURI().startsWith("mongodb://127.0.0.1:27017/") ||
    !db.schools.findOne({
        _id: "reps-local-synthetic-school",
        schoolName: "REPS Local Synthetic School",
    }, { _id: 1 })) {
    throw new Error("Run this fixture only inside the daily local MongoDB container.");
}

const definitions = [
    { _id: "reps-local-Academic Concern", infractionName: "Academic Concern", infractionLevel: "1" },
    { _id: "reps-local-Dress Code-2", infractionName: "Dress Code", infractionLevel: "2" },
];

const missing = definitions.filter(definition => {
    const { _id, infractionName, infractionLevel } = definition;
    const semanticKey = infractionName === "Academic Concern"
        ? { infractionName }
        : { infractionName, infractionLevel };
    const matches = db.Infractions.find({ $or: [{ _id }, semanticKey] }).limit(2).toArray();
    if (matches.length > 1 || matches.some(row =>
        row.infractionName !== infractionName || row.infractionLevel !== infractionLevel)) {
        throw new Error(`Conflicting local definition for ${infractionName} level ${infractionLevel}.`);
    }
    return matches.length === 0;
});

for (const definition of missing) {
    db.Infractions.insertOne(definition);
}
printjson({ inserted: missing.length, existing: definitions.length - missing.length });
