lexer grammar Common;

INT : [0-9]+ ;
WS  : [ \t\r\n]+ -> skip ;
COMMENT : '#' ~[\r\n]* -> skip ;
LINE_COMMENT : '//' ~[\r\n]* -> skip ;
