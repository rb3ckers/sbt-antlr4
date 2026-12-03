package ai.hearn

import sbt._
import sbt.Keys._
import sbtcompat.PluginCompat.{DefOps, toFiles}
import scala.sys.process.Process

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

  private def toolClasspathTask: Def.Initialize[Task[Seq[File]]] = Def.taskDyn {
    val explicit = (Antlr4 / antlr4ToolClasspath).value
    if (explicit.nonEmpty) Def.task(explicit)
    else Def.task {
      implicit val converter: xsbti.FileConverter = fileConverter.value
      toFiles((Antlr4 / managedClasspath).value)
    }
  }

  private def generateTask: Def.Initialize[Task[Seq[File]]] = Def.task {
    val cp = toolClasspathTask.value
    val outputDir = (Antlr4 / antlr4Output).value
    val sourceDir = (Antlr4 / antlr4Source).value
    val pkg = (Antlr4 / antlr4Package).value
    val listener = (Antlr4 / antlr4Listener).value
    val visitor = (Antlr4 / antlr4Visitor).value
    val language = (Antlr4 / antlr4Language).value
    val libDir = (Antlr4 / antlr4Library).value
    val options = (Antlr4 / antlr4Options).value
    val werror = (Antlr4 / antlr4FatalWarnings).value
    val extra = (Antlr4 / antlr4ExtraArgs).value
    val log = streams.value.log
    val cacheDir = streams.value.cacheDirectory / "antlr4"
    val packageOutput = (Antlr4 / antlr4PackageOutput).value
    val baseDir = baseDirectory.value

    val antlrOutputDir = if (packageOutput)
      pkg.fold(outputDir) { p =>
        p.split('.').foldLeft(outputDir)(_ / _)
      }
    else
      outputDir

    if (cp.isEmpty) {
      sys.error(
        "ANTLR4 tool classpath is empty. Either set `Antlr4 / antlr4Version` " +
        "to Some(version) for auto-resolution, or override `Antlr4 / antlr4ToolClasspath` with jars."
      )
    }

    val grammars = (sourceDir ** "*.g4").get().toSet
    if (grammars.isEmpty) {
      log.debug(s"No .g4 files in $sourceDir — skipping ANTLR4 generation")
      Seq.empty
    } else {
      val toolArgs = antlrArgs(
        classpath = cp,
        outputDir = antlrOutputDir,
        packageName = pkg,
        listener = listener,
        visitor = visitor,
        language = language,
        libDir = libDir,
        options = options,
        werror = werror,
        extra = extra
      )

      // Regenerate when settings change, not just grammars.
      val fnCacheDir = cacheDir / "fn"
      val argsStamp = cacheDir / "args"
      val prevOutputs = cacheDir / "outputs"
      val fingerprint = toolArgs.mkString("\n")
      if (!argsStamp.exists() || IO.read(argsStamp) != fingerprint) IO.delete(fnCacheDir)

      val cachedFn = FileFunction.cached(fnCacheDir) { (_: Set[File]) =>
        if (prevOutputs.exists()) IO.delete(IO.readLines(prevOutputs).map(new File(_)))
        antlrOutputDir.mkdirs()
        val exitCode = runAntlr(toolArgs, grammars, baseDir, log)
        if (exitCode != 0) sys.error(s"ANTLR4 code generation failed (exit code $exitCode)")
        val generated = (outputDir ** ("*.java" | "*.cs" | "*.py" | "*.js" | "*.ts" | "*.go" | "*.cpp" | "*.h" | "*.swift" | "*.dart")).get().toSet
        IO.writeLines(prevOutputs, generated.toSeq.map(_.getAbsolutePath))
        IO.write(argsStamp, fingerprint)
        generated
      }
      cachedFn(grammars).toSeq
    }
  }

  private def antlrArgs(
      classpath: Seq[File],
      outputDir: File,
      packageName: Option[String],
      listener: Boolean,
      visitor: Boolean,
      language: Option[String],
      libDir: Option[File],
      options: Map[String, String],
      werror: Boolean,
      extra: Seq[String]
  ): Seq[String] = {
    val cpStr = classpath.map(_.getAbsolutePath).mkString(java.io.File.pathSeparator)
    val args = Vector.newBuilder[String]
    args += "-cp" += cpStr += "org.antlr.v4.Tool"
    args += "-o" += outputDir.getAbsolutePath
    args += "-Xexact-output-dir"
    packageName.foreach { p => args += "-package" += p }
    libDir.foreach { d => args += "-lib" += d.getAbsolutePath }
    language.foreach { lang => args += s"-Dlanguage=$lang" }
    options.foreach { case (k, v) => args += s"-D$k=$v" }
    args += (if (listener) "-listener" else "-no-listener")
    args += (if (visitor) "-visitor" else "-no-visitor")
    if (werror) args += "-Werror"
    extra.foreach(a => args += a)
    args.result()
  }

  // ANTLR writes the grammar path into generated files; relative paths keep them independent of the checkout location.
  private def runAntlr(toolArgs: Seq[String], srcFiles: Set[File], baseDir: File, log: Logger): Int = {
    val base = baseDir.toPath.toAbsolutePath.normalize
    def grammarArg(f: File): String = {
      val p = f.toPath.toAbsolutePath.normalize
      if (p.startsWith(base)) base.relativize(p).toString else p.toString
    }
    val cmd = toolArgs ++ srcFiles.toSeq.sorted.map(grammarArg)
    log.info(s"ANTLR4: java ${cmd.mkString(" ")}")
    Process("java" +: cmd, base.toFile) ! log
  }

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
    },
    antlr4Generate := generateTask.value
  )) ++ Seq(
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
