enablePlugins(Antlr4Plugin)

scalaVersion := "3.9.0"

// The sbt 2 disk cache outlives test runs; a unique input keeps each run from restoring an earlier run's output.
val salt = {
  val id = java.util.UUID.randomUUID.toString
  IO.write(file("src/main/antlr4-imports/salt.txt"), id)
  id
}

Antlr4 / antlr4ExtraArgs := Seq("-Xlog")
Antlr4 / antlr4Library := Some(baseDirectory.value / "src" / "main" / "antlr4-imports")
Antlr4 / antlr4Package := Some("example")

// -Xlog makes every ANTLR run leave an antlr-*.log file in the project directory.
lazy val assertRan = inputKey[Unit]("assertRan <yes|no|any on sbt 1> <yes|no|any on sbt 2>: ANTLR ran since the last check")

assertRan := {
  val Seq(sbt1, sbt2) = Def.spaceDelimited("<sbt1> <sbt2>").parsed
  val expected = if (sbtVersion.value.startsWith("1.")) sbt1 else sbt2
  val logs = (baseDirectory.value * "antlr-*.log").get()
  assert(expected == "any" || logs.nonEmpty == (expected == "yes"), s"expected ANTLR to ${if (expected == "yes") "run" else "not run"}, found ${logs.size} runs")
  IO.delete(logs)
}

lazy val generated = inputKey[Unit]("generated <exists|absent> <file>: state of a file in the ANTLR output directory")

generated := {
  val Seq(state, name) = Def.spaceDelimited("<state> <file>").parsed
  val file = (Antlr4 / antlr4Output).value / name
  assert(file.exists == (state == "exists"), s"expected $file to be ${state}")
}

lazy val deleteGenerated = taskKey[Unit]("Deletes the generated sources, as in a fresh checkout")

deleteGenerated := IO.delete((Antlr4 / antlr4Output).value)

lazy val checkHeader = taskKey[Unit]("Generated headers reference the grammar relative to the project")

checkHeader := {
  val first = IO.readLines((Antlr4 / antlr4Output).value / "CalcParser.java").head
  assert(first == "// Generated from src/main/antlr4/Calc.g4 by ANTLR 4.13.2", first)
}

lazy val plantOtherGenerator = taskKey[Unit]("Simulates a file of another generator in the output directory, listed by the previous plugin version")

plantOtherGenerator := {
  val other = (Antlr4 / antlr4Output).value / "Other.java"
  IO.write(other, "class Other {}")
  // Only the sbt 2 task reads this file; sbt 1 keeps its own list and would delete the file.
  if (sbtVersion.value.startsWith("2.")) {
    IO.writeLines((Antlr4 / antlr4Generate / streams).value.cacheDirectory / "antlr4" / "outputs", Seq(other.getAbsolutePath))
  }
}
