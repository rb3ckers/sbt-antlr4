grammar Calc;
import Common;

expr : INT (('+' | '-') INT)* ;
