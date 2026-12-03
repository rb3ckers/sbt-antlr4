package ai.hearn

import sbt._
import sbt.Keys._
import sbtcompat.PluginCompat.DefOps

object Antlr4Plugin extends AutoPlugin {
  object autoImport {
    val Antlr4 = config("antlr4")
    @transient
    val antlr4Generate = taskKey[Seq[File]]("Generate sources from ANTLR4 grammars")
    val antlr4Version = settingKey[Option[String]]("ANTLR4 version to auto-resolve; None disables auto-resolution")
    @transient
    val antlr4ToolClasspath = taskKey[Seq[File]]("ANTLR4 tool jars — when non-empty, overrides the auto-resolved classpath")
    val antlr4Source = settingKey[File]("Directory containing .g4 grammar files")
    val antlr4Output = settingKey[File]("Output directory for generated sources")
    val antlr4Package = settingKey[Option[String]]("Package/namespace for generated code")
    val antlr4Listener = settingKey[Boolean]("Generate parse tree listener")
    val antlr4Visitor = settingKey[Boolean]("Generate parse tree visitor")
    val antlr4Language = settingKey[Option[String]]("Target language (Java, CSharp, Python3, Go, Cpp, etc.)")
    val antlr4Library = settingKey[Option[File]]("Directory for imported grammars and .tokens files")
    val antlr4FatalWarnings = settingKey[Boolean]("Treat warnings as errors")
    val antlr4Options = settingKey[Map[String, String]]("Grammar-level -D<key>=<value> overrides")
    val antlr4ExtraArgs = settingKey[Seq[String]]("Additional raw CLI arguments passed to the ANTLR4 tool")
    val antlr4PackageOutput = settingKey[Boolean]("Place generated sources below antlr4Output according to antlr4Package")
  }
  import autoImport._

  override def trigger = noTrigger
  override def requires = plugins.JvmPlugin

  override def projectSettings: Seq[Setting[_]] = inConfig(Antlr4)(Seq(
    antlr4Version := Some("4.13.2"),
    antlr4ToolClasspath := Seq.empty,
    antlr4Source := (Compile / sourceDirectory).value / "antlr4",
    antlr4Output := (Compile / sourceManaged).value / "antlr4",
    antlr4Package := None,
    antlr4Listener := true,
    antlr4Visitor := false,
    antlr4Language := None,
    antlr4Library := None,
    antlr4FatalWarnings := false,
    antlr4PackageOutput := false,
    antlr4Options := Map.empty,
    antlr4ExtraArgs := Seq.empty,
    managedClasspath := Def.uncached {
      Antlr4Compat.managedJars(
        configuration.value,
        classpathTypes.value,
        update.value,
        fileConverter.value
      )
    }
  ) ++ Antlr4Compat.generateSettings) ++ Seq(
    ivyConfigurations += Antlr4,
    libraryDependencies ++= {
      (Antlr4 / antlr4Version).value.toSeq.flatMap { ver =>
        Seq(
          "org.antlr" % "antlr4" % ver % Antlr4,
          "org.antlr" % "antlr4-runtime" % ver
        )
      }
    },
    Compile / managedSourceDirectories += (Antlr4 / antlr4Output).value,
    Compile / sourceGenerators += (Antlr4 / antlr4Generate).taskValue,
    cleanFiles += (Antlr4 / antlr4Output).value
  )
}
