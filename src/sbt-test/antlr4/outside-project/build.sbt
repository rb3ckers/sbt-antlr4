scalaVersion := "3.9.0"

// A relative antlr4Source resolves against the build directory, outside the sub project's directory.
lazy val sub = (project in file("sub"))
  .enablePlugins(Antlr4Plugin)
  .settings(
    scalaVersion := "3.9.0",
    Antlr4 / antlr4Source := new File("shared-grammars")
  )

lazy val checkHeader = taskKey[Unit]("Grammars outside the project directory are referenced by absolute path")

checkHeader := {
  val header = IO.readLines((sub / Antlr4 / antlr4Output).value / "SharedParser.java").head
  val expected = (file("shared-grammars") / "Shared.g4").getAbsolutePath
  assert(header == s"// Generated from $expected by ANTLR 4.13.2", header)
}
