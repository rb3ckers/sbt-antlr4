import example.{CalcLexer, CalcParser}
import org.antlr.v4.runtime.{CharStreams, CommonTokenStream}

object Main {
  def main(args: Array[String]): Unit = {
    val parser = new CalcParser(new CommonTokenStream(new CalcLexer(CharStreams.fromString("1 + 2 + 3"))))
    val tree = parser.expr()
    assert(tree.INT().size() == 3, s"expected 3 INTs, got ${tree.INT().size()}")
    println("ok")
  }
}
