#!/usr/bin/env python3
"""
Generates a clean, high-precision 100,000+ keyword & phrase dictionary for
Sri Lankan GCE A/L Physics, Combined Mathematics, and ICT YouTube detection.
Outputs gzip-compressed UTF-8 line-delimited files for both Chrome Extension
and Android assets (~250-400 KB compressed, O(1) HashSet n-gram matching).
"""

import gzip
import os
from pathlib import Path

BASE_ROOT = Path(r"C:\Users\wmale\OneDrive\Documents\AL FOCUS APP")

# ============================================================
# 1. Core Standalone Keywords (Single words & iconic phrases)
# ============================================================
STANDALONE = [
    # General A/L & Sri Lankan Exam Terms (English + Singlish + Sinhala)
    "gce a/l", "gce al", "a/l", "advanced level", "a level", "al exam", "a/l exam",
    "al past paper", "a/l past paper", "past paper", "marking scheme", "paper discussion",
    "paper class", "revision class", "mcq discussion", "structured essay", "essay discussion",
    "dp education", "e-thaksalawa", "ethaksalawa", "nie syllabus", "nie sri lanka",
    "term test", "model paper", "provincial paper", "royal college paper", "visakha paper",
    "ananda college paper", "nalanda college paper", "western province paper",
    "southern province paper", "central province paper", "north western province paper",
    "sabaragamuwa paper", "kuppiya", "al kuppiya", "a/l kuppiya", "tute discussion",
    "speed revision", "final seminar", "guess paper", "guessing paper", "mcq tricks",
    "short notes", "formula sheet", "theory class", "rapid revision", "full syllabus",
    "2nd shy", "second shy", "1st shy", "first shy", "3rd shy", "z score", "z-score",
    "island rank", "district rank", "english medium", "sinhala medium",
    # Sinhala Unicode Core
    "උසස් පෙළ", "භෞතික විද්‍යාව", "සංයුක්ත ගණිතය", "තොරතුරු තාක්ෂණය",
    "පසුගිය ප්‍රශ්න පත්‍ර", "බහුවරණ", "ව්‍යුහගත රචනා", "රචනා ප්‍රශ්න",
    "යාන්ත්‍ර විද්‍යාව", "දෝලන හා තරංග", "තාප භෞතිකය", "තාපගතිය",
    "ගුරුත්වාකර්ෂණ ක්ෂේත්‍ර", "ස්ථිති විද්‍යුත් ක්ෂේත්‍ර", "චුම්බක ක්ෂේත්‍ර",
    "ධාරා විද්‍යුතය", "ඉලෙක්ට්‍රොනික විද්‍යාව", "පදාර්ථයේ යාන්ත්‍රික ගුණ",
    "පදාර්ථ හා විකිරණ", "මිනුම්", "අවකලනය", "අනුකලනය", "ත්‍රිකෝණමිතිය",
    "සංකීර්ණ සංඛ්‍යා", "න්‍යාස", "දෛශික", "ස්ථිතිකය", "ගතිකය", "සම්භාවිතාව",
    "සංඛ්‍යානය", "තර්ක ද්වාර", "බූලියන් වීජ ගණිතය", "දත්ත සමුදාය", "පරිගණක ජාල",
    "මෙහෙයුම් පද්ධති", "පයිතන්", "වෙබ් අඩවි නිර්මාණය", "පද්ධති විශ්ලේෂණය",
    # Physics Core
    "physics", "bhauthika", "bauthika", "bhauthika vidyawa", "vernier caliper",
    "micrometer screw gauge", "spherometer", "travelling microscope", "dimensional analysis",
    "kinematics", "projectile motion", "newton's laws", "newtons laws", "momentum",
    "rotational motion", "moment of inertia", "torque", "angular momentum", "circular motion",
    "centripetal force", "fluid mechanics", "archimedes principle", "bernoulli theorem",
    "bernoulli equation", "poiseuille", "stokes law", "viscosity", "surface tension",
    "capillarity", "simple harmonic motion", "shm", "damped oscillations", "resonance",
    "progressive waves", "stationary waves", "standing waves", "sonometer", "resonance tube",
    "doppler effect", "geometrical optics", "snells law", "total internal reflection",
    "refraction", "prism", "thin lenses", "compound microscope", "astronomical telescope",
    "diffraction", "interference", "youngs double slit", "polarization", "thermal physics",
    "thermodynamics", "specific heat capacity", "latent heat", "calorimetry", "ideal gas law",
    "kinetic theory", "heat transfer", "thermal conductivity", "searles method", "newtons law of cooling",
    "gravitational field", "keplers laws", "escape velocity", "orbital velocity", "geostationary",
    "electrostatics", "coulombs law", "gauss law", "electric field", "electric potential",
    "capacitors", "dielectrics", "current electricity", "ohms law", "kirchhoff",
    "kirchhoffs laws", "wheatstone bridge", "meter bridge", "potentiometer", "internal resistance",
    "magnetic field", "biot savart", "ampere law", "lorentz force", "hall effect",
    "electromagnetic induction", "faradays law", "lenzs law", "alternating current", "transformer",
    "electronics", "semiconductor", "pn junction", "diode", "rectifier", "zener diode",
    "transistor", "bjt", "common emitter", "op amp", "operational amplifier", "inverting amplifier",
    "non inverting amplifier", "elasticity", "hookes law", "youngs modulus", "stress strain",
    "matter and radiation", "blackbody radiation", "photoelectric effect", "einsteins equation",
    "x rays", "x-rays", "de broglie", "bohr model", "nuclear physics", "radioactivity",
    "half life", "nuclear fission", "nuclear fusion", "binding energy", "quark", "lepton",
    # Combined Maths Core
    "combined maths", "combined mathematics", "pure maths", "applied maths",
    "sanyuktha ganithaya", "ganithaya", "differentiation", "integration", "calculus",
    "trigonometry", "quadratic equation", "quadratic function", "polynomials", "remainder theorem",
    "factor theorem", "partial fractions", "binomial theorem", "binomial expansion",
    "mathematical induction", "complex numbers", "argand diagram", "de moivre", "de moivres theorem",
    "matrices", "determinants", "cramers rule", "permutations", "combinations",
    "coordinate geometry", "straight line", "circle geometry", "tangent normal",
    "limits", "limits and continuity", "lhopitals rule", "differential equations",
    "maclaurin series", "taylor series", "curve sketching", "maxima minima", "inequalities",
    "modulus inequalities", "series summation", "sigma notation", "method of differences",
    "vectors", "dot product", "cross product", "statics", "coplanar forces", "lamis theorem",
    "equilibrium of forces", "jointed rods", "framework", "bow notation", "friction",
    "limiting friction", "center of gravity", "centre of mass", "lamina", "dynamics",
    "rectilinear motion", "relative velocity", "projectiles", "connected particles",
    "pulley system", "work energy power", "conservation of energy", "impulse and momentum",
    "direct impact", "coefficient of restitution", "vertical circle", "conical pendulum",
    "probability", "conditional probability", "bayes theorem", "statistics", "standard deviation",
    "variance", "random variables", "binomial distribution", "normal distribution", "poisson distribution",
    # ICT Core
    "ict", "a/l ict", "al ict", "information and communication technology", "thorathuru thakshanaya",
    "logic gates", "boolean algebra", "karnaugh map", "k-map", "kmap", "sop pos",
    "de morgan", "de morgans law", "truth table", "half adder", "full adder", "flip flop",
    "number systems", "binary", "hexadecimal", "octal", "twos complement", "two's complement",
    "ones complement", "bcd", "ascii", "unicode", "utf-8", "floating point", "data representation",
    "computer architecture", "von neumann", "fetch execute", "fetch decode execute",
    "cpu registers", "cache memory", "ram rom", "operating systems", "process states",
    "process scheduling", "round robin", "fcfs", "sjf", "memory management", "paging",
    "virtual memory", "deadlock", "computer networks", "networking", "osi model", "tcp/ip",
    "tcp ip", "subnetting", "vlsm", "ip addressing", "ipv4", "ipv6", "cidr", "subnet mask",
    "dns", "dhcp", "http https", "ftp", "smtp", "routing", "switching", "mac address",
    "topologies", "transmission media", "fiber optics", "multiplexing", "error detection",
    "parity bit", "checksum", "crc", "database", "dbms", "rdbms", "sql", "mysql",
    "er diagram", "eer diagram", "cardinality", "normalization", "1nf", "2nf", "3nf", "bcnf",
    "primary key", "foreign key", "candidate key", "composite key", "sql joins", "ddl dml",
    "python", "python programming", "python tutorial", "flowchart", "pseudocode", "algorithm",
    "data structures", "linked list", "stack queue", "binary tree", "sorting", "searching",
    "recursion", "file handling", "html", "css", "php", "javascript", "web development",
    "sdlc", "waterfall model", "agile model", "spiral model", "dfd", "data flow diagram",
    "context diagram", "system analysis", "feasibility study", "e-commerce", "ecommerce",
    "b2b b2c", "digital signature", "encryption", "public key", "symmetric encryption",
    "iot", "arduino", "sensors actuators", "ai machine learning", "cloud computing", "multi agent",
]

# ============================================================
# 2. Structured Domain Vocabulary for High-Precision Cross-Product (>100,000)
# ============================================================
PHYSICS_TOPICS = [
    "physics", "bhauthika", "measurements", "units and dimensions", "vernier caliper",
    "micrometer screw gauge", "spherometer", "travelling microscope", "errors and uncertainties",
    "mechanics", "kinematics", "motion graphs", "projectiles", "newtons laws", "momentum",
    "impulse", "friction", "work energy power", "circular motion", "rotational motion",
    "moment of inertia", "torque", "angular momentum", "equilibrium", "hydrostatics",
    "fluid mechanics", "fluid dynamics", "bernoulli", "archimedes", "viscosity", "stokes law",
    "surface tension", "capillarity", "oscillations", "simple harmonic motion", "shm",
    "pendulum", "waves", "progressive waves", "stationary waves", "standing waves", "sonometer",
    "resonance tube", "sound waves", "doppler effect", "optics", "geometrical optics",
    "reflection", "refraction", "snells law", "prism", "lenses", "optical instruments",
    "microscope", "telescope", "wave optics", "interference", "diffraction", "polarization",
    "thermal physics", "thermometry", "thermal expansion", "calorimetry", "specific heat",
    "latent heat", "ideal gas", "kinetic theory", "thermodynamics", "first law thermodynamics",
    "pv diagram", "heat transfer", "thermal conductivity", "radiation", "cooling curve",
    "gravitational field", "gravitation", "keplers laws", "satellites", "escape velocity",
    "electrostatics", "electric field", "coulombs law", "gauss law", "electric potential",
    "capacitors", "capacitor circuits", "dielectrics", "current electricity", "ohms law",
    "resistivity", "kirchhoff", "kirchhoffs laws", "wheatstone bridge", "meter bridge",
    "potentiometer", "cells and emf", "internal resistance", "magnetic field", "magnetism",
    "biot savart", "lorentz force", "moving coil galvanometer", "electromagnetic induction",
    "faradays law", "lenzs law", "ac circuits", "alternating current", "transformer",
    "electronics", "semiconductors", "diode", "rectification", "zener diode", "transistor",
    "bjt amplifier", "op amp", "operational amplifier", "digital electronics", "elasticity",
    "youngs modulus", "hookes law", "stress strain", "matter and radiation", "blackbody",
    "photoelectric effect", "x rays", "de broglie", "atomic spectra", "nuclear physics",
    "radioactivity", "decay law", "half life", "nuclear energy", "particle physics",
    "practical", "unit 1", "unit 2", "unit 3", "unit 4", "unit 5", "unit 6", "unit 7",
    "unit 8", "unit 9", "unit 10", "unit 11",
]

MATHS_TOPICS = [
    "combined maths", "combined mathematics", "pure maths", "applied maths", "ganithaya",
    "sanyuktha ganithaya", "algebra", "real numbers", "indices", "logarithms", "surds",
    "quadratic equations", "quadratic functions", "polynomials", "remainder theorem",
    "factor theorem", "rational functions", "partial fractions", "inequalities",
    "modulus inequalities", "binomial theorem", "binomial expansion", "mathematical induction",
    "series", "arithmetic progression", "geometric progression", "sigma notation",
    "method of differences", "permutations", "combinations", "matrices", "determinants",
    "inverse matrix", "cramers rule", "complex numbers", "argand diagram", "de moivre",
    "trigonometry", "trigonometric identities", "trigonometric equations", "inverse trig",
    "sine rule", "cosine rule", "coordinate geometry", "straight line", "pair of straight lines",
    "circle geometry", "circle equation", "tangent and normal", "locus", "limits",
    "continuity", "differentiation", "first principles", "chain rule", "product rule",
    "quotient rule", "implicit differentiation", "parametric differentiation", "curve sketching",
    "maxima minima", "rates of change", "integration", "indefinite integral", "definite integral",
    "integration by parts", "integration by substitution", "area under curve", "volume of revolution",
    "differential equations", "maclaurin series", "vectors", "vector algebra", "dot product",
    "statics", "coplanar forces", "resultant force", "lamis theorem", "moments", "couples",
    "equilibrium", "jointed rods", "frameworks", "friction", "centre of gravity", "centre of mass",
    "kinematics", "motion graphs", "relative velocity", "projectiles", "dynamics",
    "newtons laws", "connected particles", "pulleys", "work energy power", "impulse momentum",
    "direct impact", "collision", "circular motion", "vertical circle", "shm",
    "probability", "conditional probability", "bayes theorem", "statistics", "mean variance",
    "standard deviation", "random variables", "binomial distribution", "normal distribution",
    "pure paper 1", "applied paper 2",
]

ICT_TOPICS = [
    "ict", "al ict", "a/l ict", "thorathuru thakshanaya", "information technology",
    "concept of ict", "data and information", "information life cycle", "computer evolution",
    "computer generations", "number systems", "binary arithmetic", "octal", "hexadecimal",
    "twos complement", "ones complement", "bcd", "ascii", "unicode", "floating point",
    "data representation", "logic gates", "combinational logic", "boolean algebra",
    "boolean simplification", "de morgan", "karnaugh map", "k-map", "kmap", "sop", "pos",
    "truth table", "half adder", "full adder", "flip flops", "computer architecture",
    "von neumann", "fetch execute", "cpu", "registers", "memory hierarchy", "cache memory",
    "operating systems", "os", "process management", "process states", "cpu scheduling",
    "memory management", "paging", "virtual memory", "file systems", "computer networks",
    "networking", "data communication", "transmission media", "osi model", "tcp ip", "tcp/ip",
    "ip addressing", "ipv4", "ipv6", "subnetting", "vlsm", "cidr", "subnet mask", "routing",
    "switching", "dns", "dhcp", "http", "network security", "firewall", "encryption",
    "system analysis", "sdlc", "waterfall", "agile", "dfd", "data flow diagram",
    "context diagram", "feasibility study", "database", "dbms", "rdbms", "er diagram",
    "eer diagram", "relational model", "normalization", "1nf", "2nf", "3nf", "primary key",
    "foreign key", "sql", "mysql", "sql queries", "select join", "ddl", "dml",
    "programming", "algorithms", "flowcharts", "pseudocode", "python", "python functions",
    "python lists", "python loops", "python file handling", "recursion", "sorting algorithms",
    "searching algorithms", "web development", "html", "html5", "css", "css3", "php",
    "php mysql", "javascript", "ecommerce", "e-commerce", "iot", "arduino", "ai",
    "multi agent systems", "cloud computing", "unit 1", "unit 2", "unit 3", "unit 4",
    "unit 5", "unit 6", "unit 7", "unit 8", "unit 9", "unit 10", "unit 11", "unit 12", "unit 13",
]

STUDY_MODIFIERS = [
    "a/l", "al", "gce a/l", "gce al", "a level", "advanced level",
    "past paper", "past papers", "mcq", "mcq discussion", "mcq tricks", "mcq paper",
    "structured essay", "structured", "essay", "essay question", "essay discussion",
    "paper discussion", "paper class", "marking scheme", "theory", "theory class",
    "revision", "revision class", "speed revision", "rapid revision", "full revision",
    "tute", "tute discussion", "kuppiya", "seminar", "final seminar", "model paper",
    "term test", "provincial paper", "short notes", "summary", "full lesson",
    "lesson", "chapter", "part 1", "part 2", "part 3", "part 4", "part 5", "part 6",
    "day 1", "day 2", "day 3", "day 4", "episode 1", "episode 2", "lecture",
    "explained", "tutorial", "problems", "questions", "answers", "solutions",
    "formulas", "equations", "derivation", "examples", "practice", "exam prep",
    "sinhala", "english medium", "sinhala medium", "sri lanka", "nie",
    "paper 1", "paper 2", "paper i", "paper ii",
    "2010", "2011", "2012", "2013", "2014", "2015", "2016", "2017", "2018", "2019",
    "2020", "2021", "2022", "2023", "2024", "2025", "2026", "2027", "2028", "2029", "2030",
]

AL_YEARS = [str(y) for y in range(1990, 2031)]

SL_TEACHERS_CHANNELS = [
    "dp education", "e-thaksalawa", "ethaksalawa", "nie sri lanka",
    "amith pussella", "anuradha perera", "mahen jecob", "mahen jacob",
    "samitha rathnayake", "sujith liyanage", "nilantha jayasuriya", "darshana ukuwela",
    "keerti dharmasiri", "pussella", "ukuwela", "jecob",
    "ruwan darshana", "dushyantha mahabaduge", "ravindu bandaranayake",
    "solangaarachchi", "sudantha", "janaka abeywardana", "pradeep",
    "bhanuka ekanayake", "sahan sudaraka", "tharindu lakshan", "rasika",
    "ict from a to z", "learn ict", "al ict kuppiya", "physics kuppiya",
    "combined maths kuppiya", "maths kuppiya", "ict kuppiya",
    "3blue1brown", "organic chemistry tutor", "professor leonard", "eddie woo",
    "khan academy", "mit opencourseware", "michel van biezen", "walter lewin",
    "computerphile", "cs50", "freecodecamp", "neso academy", "ben eater",
    "networkchuck", "fireship", "bro code", "traversy media", "apna college",
    "codewithharry", "gate smashers", "jenny lectures", "abdul bari",
]

SUBJECT_TAGS = [
    "physics", "combined maths", "pure maths", "applied maths", "ict",
    "al physics", "a/l physics", "al maths", "a/l maths", "al ict", "a/l ict",
    "gce al physics", "gce al maths", "gce al ict", "al combined maths",
    "bhauthika", "ganithaya", "thorathuru",
]

PAPER_KINDS = [
    "mcq", "essay", "structured", "structured essay", "past paper", "marking scheme",
    "paper 1", "paper 2", "paper i", "paper ii", "part a", "part b", "part c",
    "revision", "theory", "seminar", "model paper", "term test", "provincial paper",
    "tute", "discussion", "answers", "solutions", "full paper", "final paper",
    "mcq 1", "mcq 2", "mcq 10", "mcq 20", "mcq 25", "mcq 30", "mcq 40", "mcq 50",
    "q1", "q2", "q3", "q4", "q5", "q6", "q7", "q8", "q9", "q10",
    "question 1", "question 2", "question 3", "question 4", "question 5",
    "question 6", "question 7", "question 8", "question 9", "question 10",
]

PREFIX_MODIFIERS = [
    "a/l", "al", "gce al", "gce a/l", "2024", "2025", "2026", "2027", "2028",
    "physics", "combined maths", "pure maths", "applied maths", "ict",
    "sinhala", "english medium", "revision", "theory", "past paper", "mcq",
    "essay", "structured", "full", "complete", "easy", "basic", "advanced",
]


def build_corpus() -> list[str]:
    kws: set[str] = set()

    def add(s: str):
        c = " ".join(s.strip().lower().split())
        if len(c) >= 2:
            kws.add(c)

    # 1. Standalone terms & teachers
    for item in STANDALONE:
        add(item)
    for t in SL_TEACHERS_CHANNELS:
        add(t)

    # 2. Subject Topics x Study Modifiers (~360 topics x ~95 modifiers = ~34,000)
    all_topics = PHYSICS_TOPICS + MATHS_TOPICS + ICT_TOPICS
    for topic in all_topics:
        add(topic)
        for mod in STUDY_MODIFIERS:
            if mod != topic:
                add(f"{topic} {mod}")

    # 3. Prefix Modifiers x Subject Topics (~27 x ~360 = ~9,700)
    for pref in PREFIX_MODIFIERS:
        for topic in all_topics:
            if pref != topic and not topic.startswith(pref):
                add(f"{pref} {topic}")

    # 4. Years (1990-2030) x Subject Tags x Paper Kinds (41 x 18 x 45 = ~33,210)
    for y in AL_YEARS:
        for subj in SUBJECT_TAGS:
            add(f"{y} {subj}")
            add(f"{subj} {y}")
            for pk in PAPER_KINDS:
                add(f"{y} {subj} {pk}")

    # 5. Subject Tags x Years x Core Exam Variants (~18 x 41 x 20 = ~14,760)
    short_kinds = [
        "mcq", "essay", "structured", "past paper", "marking scheme",
        "paper 1", "paper 2", "revision", "discussion", "answers",
        "solutions", "model paper", "term test", "seminar", "tute",
        "english medium", "sinhala medium", "full paper", "part 1", "part 2",
    ]
    for subj in SUBJECT_TAGS:
        for y in AL_YEARS:
            for pk in short_kinds:
                add(f"{subj} {y} {pk}")

    # 6. Sri Lankan & International Teachers x Topics / Paper Kinds (~53 x 180 = ~9,500)
    teacher_topics = (
        PHYSICS_TOPICS[:45] + MATHS_TOPICS[:45] + ICT_TOPICS[:45] +
        ["past paper", "revision", "theory", "mcq", "essay", "structured", "seminar", "tute",
         "2023", "2024", "2025", "2026", "2027", "2028", "paper class", "speed revision",
         "physics", "combined maths", "pure maths", "applied maths", "ict", "a/l", "al"]
    )
    for teacher in SL_TEACHERS_CHANNELS:
        for tt in teacher_topics:
            add(f"{teacher} {tt}")

    # 7. Grade 12 & Grade 13 x Topics & Units (~2 x 360 x 4 = ~2,880)
    for grade in ["grade 12", "grade 13", "g12", "g13"]:
        for topic in all_topics:
            add(f"{grade} {topic}")
        for subj in ["physics", "combined maths", "pure maths", "applied maths", "ict"]:
            for u in range(1, 15):
                add(f"{grade} {subj} unit {u}")
                add(f"{grade} {subj} lesson {u}")
                add(f"{subj} unit {u}")
                add(f"{subj} lesson {u}")
                add(f"{subj} unit {u} revision")
                add(f"{subj} unit {u} mcq")
                add(f"{subj} unit {u} past paper")
                add(f"{subj} unit {u} theory")

    # 8. Past Paper Question Numbers (1990-2030) for Physics/Maths/ICT MCQ 1-50 & Essay 1-10
    for y in range(2000, 2031):
        for subj in ["physics", "combined maths", "ict"]:
            for q in range(1, 51):
                add(f"{y} {subj} mcq {q}")
            for q in range(1, 11):
                add(f"{y} {subj} essay {q}")
                add(f"{y} {subj} structured {q}")

    return sorted(kws)


def main():
    words = build_corpus()
    print(f"Generated {len(words):,} unique GCE A/L Physics, Combined Maths & ICT keywords!")
    assert len(words) >= 100_000, f"Expected >= 100,000 keywords, got {len(words)}"

    payload = ("\n".join(words) + "\n").encode("utf-8")
    compressed = gzip.compress(payload, compresslevel=9)
    print(f"Uncompressed size: {len(payload) / 1024:.1f} KB | Gzipped size: {len(compressed) / 1024:.1f} KB")

    targets = [
        BASE_ROOT / "extension" / "al_keywords_100k.txt.gz",
        BASE_ROOT / "dist" / "extension" / "al_keywords_100k.txt.gz",
        BASE_ROOT / "lockin-android" / "app" / "src" / "main" / "assets" / "al_keywords_100k.txt.gz",
    ]
    for path in targets:
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(compressed)
        print(f"Wrote {path}")


if __name__ == "__main__":
    main()
