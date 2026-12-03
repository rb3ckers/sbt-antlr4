enablePlugins(Antlr4Plugin)

scalaVersion := "3.9.0"

Antlr4 / antlr4Version := Some("4.13.2")
Antlr4 / antlr4Output := baseDirectory.value / "target" / "antlr4-generated"
Antlr4 / antlr4Package := Some("example.expr")
Antlr4 / antlr4Listener := true
Antlr4 / antlr4Visitor := true

lazy val checkHeaders = taskKey[Unit]("Generated file headers must not contain absolute paths")

checkHeaders := {
  val out = (Antlr4 / antlr4Output).value
  Seq("ExprParser.java", "ExprLexer.java").foreach { name =>
    val first = IO.readLines(out / name).head
    assert(first == "// Generated from src/main/antlr4/Expr.g4 by ANTLR 4.13.2", s"$name: got '$first'")
  }
  val base = baseDirectory.value.getAbsolutePath
  (out ** "*.java").get().foreach { f =>
    assert(!IO.read(f).contains(base), s"$f contains the absolute base directory")
  }
}
