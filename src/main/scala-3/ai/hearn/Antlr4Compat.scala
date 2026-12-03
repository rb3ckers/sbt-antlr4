package ai.hearn

import ai.hearn.Antlr4Plugin.autoImport.*
import sbt.*
import sbt.Keys.*
import sbt.librarymanagement.{Configuration, UpdateReport}
import sbt.util.CacheImplicits.given
import xsbti.HashedVirtualFileRef

import java.nio.file.Files

private[hearn] object Antlr4Compat:
  def managedJars(
      config: Configuration,
      jarTypes: Set[String],
      report: UpdateReport,
      converter: xsbti.FileConverter
  ): Classpath =
    Classpaths.managedJars(config, jarTypes, report, converter)

  private val antlr4GrammarInputs = taskKey[Seq[HashedVirtualFileRef]]("Every file under the grammar and library directories; grammars import each other")
  private val antlr4ToolInputs = taskKey[Seq[HashedVirtualFileRef]]("ANTLR4 tool jars")
  private val antlr4CacheOptions = taskKey[String]("Every setting that affects the generated output, without absolute paths")
  @transient private val antlr4Invocation = taskKey[Antlr4Generator.Invocation]("Resolved ANTLR4 invocation")
  private val antlr4GenerateCached = taskKey[Seq[HashedVirtualFileRef]]("Generated files, restored from the action cache when the inputs are unchanged")

  private def id(converter: xsbti.FileConverter, file: File): String = converter.toVirtualFileRef(file.toPath).id

  private def hashed(converter: xsbti.FileConverter, files: Seq[File]): Seq[HashedVirtualFileRef] =
    files.map(f => converter.toVirtualFile(f.toPath): HashedVirtualFileRef)

  private def cachedGenerate: Def.Initialize[Task[Seq[HashedVirtualFileRef]]] =
    Def.cachedTask {
      val converter = fileConverter.value
      val grammars = (Antlr4 / antlr4GrammarInputs).value
      val tools = (Antlr4 / antlr4ToolInputs).value
      val options = (Antlr4 / antlr4CacheOptions).value
      val inv = Def.uncached((Antlr4 / antlr4Invocation).value)
      val log = Def.uncached(streams.value.log)
      val scratch = Def.uncached(streams.value.cacheDirectory / "antlr4" / "scratch")
      if inv.grammars.isEmpty then Seq.empty[HashedVirtualFileRef]
      else
        Antlr4Generator.generateIsolated(inv, scratch, log).map { f =>
          val ref = converter.toVirtualFile(f.toPath)
          Def.declareOutput(ref)
          ref: HashedVirtualFileRef
        }
    }

  // sbt only caches outputs below its output directory; any other antlr4Output keeps the unchanged generator.
  private def generateTask: Def.Initialize[Task[Seq[File]]] = Def.taskDyn {
    val converter = fileConverter.value
    val outputDir = (Antlr4 / antlr4Output).value
    if id(converter, outputDir).startsWith("${OUT}/") then restoreTask else Antlr4Generator.incrementalTask
  }

  private def restoreTask: Def.Initialize[Task[Seq[File]]] = Def.task {
    val converter = fileConverter.value
    val outputs = (Antlr4 / antlr4GenerateCached).value.map(ref => converter.toPath(ref).toFile)
    Antlr4Generator.replaceOutputs(streams.value.cacheDirectory / "antlr4" / "cached-outputs", (Antlr4 / antlr4Output).value, outputs)
    outputs.filter(f => Antlr4Generator.SourceFilter.accept(f))
  }

  def generateSettings: Seq[Setting[?]] = Seq(
    antlr4Invocation := Def.uncached(Antlr4Generator.invocationTask.value),
    antlr4GrammarInputs := Def.uncached {
      val base = baseDirectory.value.getAbsoluteFile.toPath.normalize
      val dirs = ((Antlr4 / antlr4Source).value +: (Antlr4 / antlr4Library).value.toSeq).filter(_.isDirectory)
      // Extra arguments naming existing files or directories (e.g. `-lib`) are inputs too; ANTLR resolves them from the project directory.
      // A named directory is searched like `-lib`: only the grammars and token files directly inside it.
      val referenced = (Antlr4 / antlr4ExtraArgs).value
        .flatMap(a => scala.util.Try(base.resolve(a).normalize).toOption)
        .filter(p => Files.exists(p))
        .map(_.toFile)
        .flatMap(f => if f.isDirectory then (f * ("*.g4" | "*.tokens")).get() else Seq(f))
      val files = (dirs.flatMap(d => (d ** -DirectoryFilter).get()) ++ referenced).distinct.sortBy(_.getPath)
      hashed(fileConverter.value, files)
    },
    antlr4ToolInputs := Def.uncached {
      val files = Antlr4Generator.toolClasspathTask.value.filter(_.exists).flatMap { f =>
        if f.isDirectory then (f ** -DirectoryFilter).get() else Seq(f)
      }
      hashed(fileConverter.value, files)
    },
    antlr4CacheOptions := Def.uncached {
      val converter = fileConverter.value
      val inv = (Antlr4 / antlr4Invocation).value
      val implementation = Option(Antlr4Plugin.getClass.getPackage.getImplementationVersion).getOrElse("unversioned")
      Seq(
        s"plugin=$implementation",
        s"base=${id(converter, inv.baseDir)}",
        s"output=${id(converter, inv.outputDir)}",
        s"antlrOutput=${id(converter, inv.antlrOutputDir)}",
        s"lib=${(Antlr4 / antlr4Library).value.map(id(converter, _))}",
        s"version=${(Antlr4 / antlr4Version).value}",
        s"package=${(Antlr4 / antlr4Package).value}",
        s"listener=${(Antlr4 / antlr4Listener).value}",
        s"visitor=${(Antlr4 / antlr4Visitor).value}",
        s"language=${(Antlr4 / antlr4Language).value}",
        s"werror=${(Antlr4 / antlr4FatalWarnings).value}",
        s"options=${(Antlr4 / antlr4Options).value.toSeq.sorted}",
        s"extra=${(Antlr4 / antlr4ExtraArgs).value}"
      ).mkString("\n")
    },
    antlr4GenerateCached := cachedGenerate.value,
    antlr4Generate := Def.uncached(generateTask.value)
  )
