package ai.hearn

import ai.hearn.Antlr4Plugin.autoImport._
import sbt._
import sbt.Keys._
import sbtcompat.PluginCompat.toFiles
import scala.sys.process.Process

private[hearn] object Antlr4Generator {
  final case class Invocation(
      toolClasspath: Seq[File],
      outputDir: File,
      antlrOutputDir: File,
      baseDir: File,
      grammars: Set[File],
      args: File => Seq[String]
  )

  val SourceFilter: FileFilter =
    "*.java" | "*.cs" | "*.py" | "*.js" | "*.ts" | "*.go" | "*.cpp" | "*.h" | "*.swift" | "*.dart"

  def toolClasspathTask: Def.Initialize[Task[Seq[File]]] = Def.taskDyn {
    val explicit = (Antlr4 / antlr4ToolClasspath).value
    if (explicit.nonEmpty) Def.task(explicit)
    else Def.task {
      implicit val converter: xsbti.FileConverter = fileConverter.value
      toFiles((Antlr4 / managedClasspath).value)
    }
  }

  def invocationTask: Def.Initialize[Task[Invocation]] = Def.task {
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

    Invocation(
      toolClasspath = cp,
      outputDir = outputDir,
      antlrOutputDir = antlrOutputDir,
      baseDir = baseDir,
      grammars = (sourceDir ** "*.g4").get().toSet,
      args = out => antlrArgs(
        classpath = cp,
        outputDir = out,
        packageName = pkg,
        listener = listener,
        visitor = visitor,
        language = language,
        libDir = libDir,
        options = options,
        werror = werror,
        extra = extra
      )
    )
  }

  /** Local incremental generator (`FileFunction.cached`): sbt 1, and sbt 2 when the action cache cannot hold the output. */
  def incrementalTask: Def.Initialize[Task[Seq[File]]] = Def.task {
    val inv = invocationTask.value
    val log = streams.value.log
    val cacheDir = streams.value.cacheDirectory / "antlr4"
    val fnCacheDir = cacheDir / "fn"
    val outputList = cacheDir / "outputs"

    if (inv.grammars.isEmpty) {
      log.debug(s"No .g4 files in ${(Antlr4 / antlr4Source).value} — skipping ANTLR4 generation")
      IO.delete(fnCacheDir)
      replaceOutputs(outputList, inv.outputDir, Seq.empty)
      Seq.empty
    } else {
      // Regenerate when settings change, not just grammars.
      val argsStamp = cacheDir / "args"
      val fingerprint = inv.args(inv.antlrOutputDir).mkString("\n")
      if (!argsStamp.exists() || IO.read(argsStamp) != fingerprint) IO.delete(fnCacheDir)

      val cachedFn = FileFunction.cached(fnCacheDir) { (_: Set[File]) =>
        val generated = generateIsolated(inv, cacheDir / "scratch", log)
        replaceOutputs(outputList, inv.outputDir, generated)
        IO.write(argsStamp, fingerprint)
        generated.filter(SourceFilter.accept).toSet
      }
      cachedFn(inv.grammars).toSeq
    }
  }

  // Generates into a scratch directory and moves the result into place, so a failed run leaves no partial output and a file linked from the action cache is never written through.
  def generateIsolated(inv: Invocation, scratch: File, log: Logger): Seq[File] = {
    IO.delete(scratch)
    try {
      val scratchOut = new File(scratch, inv.outputDir.toPath.relativize(inv.antlrOutputDir.toPath).toString)
      scratchOut.mkdirs()
      val exitCode = runAntlr(inv.args(scratchOut), inv.grammars, inv.baseDir, log)
      if (exitCode != 0) sys.error(s"ANTLR4 code generation failed (exit code $exitCode)")
      (scratch ** -DirectoryFilter).get().sortBy(_.getPath).map { f =>
        val dest = new File(inv.outputDir, scratch.toPath.relativize(f.toPath).toString)
        IO.createDirectory(dest.getParentFile)
        java.nio.file.Files.move(f.toPath, dest.toPath, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        dest
      }
    } finally IO.delete(scratch)
  }

  /** Deletes the files listed in `listFile` that are not in `outputs`, then lists `outputs` relative to `outputDir`. */
  def replaceOutputs(listFile: File, outputDir: File, outputs: Seq[File]): Unit = {
    val base = outputDir.toPath
    // Path.resolve keeps absolute entries, as written by earlier plugin versions.
    if (listFile.exists()) {
      val keep = outputs.map(_.toPath.toAbsolutePath.normalize).toSet
      IO.delete(IO.readLines(listFile).map(l => base.resolve(l).toAbsolutePath.normalize).filterNot(keep).map(_.toFile))
    }
    IO.writeLines(listFile, outputs.map(f => base.relativize(f.toPath).toString))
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
}
