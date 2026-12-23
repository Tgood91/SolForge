package com.example.compiler

class SolidityParser(
    private val fileName: String,
    private val tokens: List<Token>,
    private val spdxLicense: String?
) {
    private var idx = 0
    val diagnostics = mutableListOf<CompilerDiagnostic>()

    fun parse(): SourceUnit {
        var pragmaVersion: String? = null
        val imports = mutableListOf<String>()
        val contracts = mutableListOf<ContractDecl>()

        while (!isAtEnd()) {
            when (current().type) {
                TokenType.PRAGMA -> pragmaVersion = parsePragma()
                TokenType.IMPORT -> imports.add(parseImport())
                TokenType.CONTRACT, TokenType.INTERFACE, TokenType.LIBRARY, TokenType.ABSTRACT -> {
                    parseContract()?.let { contracts.add(it) }
                }
                else -> {
                    val tok = current()
                    reportError(
                        "SOL100",
                        "Unexpected top-level token '${tok.lexeme}'. Expected pragma, import, or contract declaration.",
                        tok
                    )
                    advance()
                }
            }
        }

        return SourceUnit(
            fileName = fileName,
            spdxLicense = spdxLicense,
            pragmaVersion = pragmaVersion,
            imports = imports,
            contracts = contracts
        )
    }

    private fun parsePragma(): String {
        advance() // pragma
        if (match(TokenType.SOLIDITY)) {
            val sb = StringBuilder()
            while (!isAtEnd() && current().type != TokenType.SEMICOLON) {
                sb.append(advance().lexeme)
                if (current().type != TokenType.SEMICOLON && current().type != TokenType.DOT) {
                    // keep spacing clean for version constraints like >=0.8.0 <0.9.0
                    if (sb.lastOrNull() == ' ') continue
                }
            }
            expect(TokenType.SEMICOLON, "Expected ';' after pragma directive.")
            return sb.toString().trim()
        } else {
            while (!isAtEnd() && current().type != TokenType.SEMICOLON) advance()
            match(TokenType.SEMICOLON)
            return ""
        }
    }

    private fun parseImport(): String {
        advance() // import
        val sb = StringBuilder()
        while (!isAtEnd() && current().type != TokenType.SEMICOLON) {
            sb.append(advance().lexeme).append(" ")
        }
        expect(TokenType.SEMICOLON, "Expected ';' after import statement.")
        return sb.toString().trim()
    }

    private fun parseContract(): ContractDecl? {
        val startTok = current()
        val kind = when {
            match(TokenType.ABSTRACT) -> {
                expect(TokenType.CONTRACT, "Expected 'contract' after 'abstract'.")
                ContractKind.ABSTRACT_CONTRACT
            }
            match(TokenType.CONTRACT) -> ContractKind.CONTRACT
            match(TokenType.INTERFACE) -> ContractKind.INTERFACE
            match(TokenType.LIBRARY) -> ContractKind.LIBRARY
            else -> return null
        }

        val nameTok = expect(TokenType.IDENTIFIER, "Expected contract name.") ?: return null
        val bases = mutableListOf<String>()
        if (match(TokenType.IS)) {
            do {
                val baseTok = expect(TokenType.IDENTIFIER, "Expected base contract identifier.")
                if (baseTok != null) bases.add(baseTok.lexeme)
                // skip optional constructor args on inheritance
                if (match(TokenType.LPAREN)) {
                    var depth = 1
                    while (!isAtEnd() && depth > 0) {
                        when (advance().type) {
                            TokenType.LPAREN -> depth++
                            TokenType.RPAREN -> depth--
                            else -> {}
                        }
                    }
                }
            } while (match(TokenType.COMMA))
        }

        expect(TokenType.LBRACE, "Expected '{' to open contract body.")

        val stateVars = mutableListOf<StateVarDecl>()
        val structs = mutableListOf<StructDecl>()
        val enums = mutableListOf<EnumDecl>()
        val events = mutableListOf<EventDecl>()
        val errors = mutableListOf<ErrorDecl>()
        val modifiers = mutableListOf<ModifierDecl>()
        var constructor: ConstructorDecl? = null
        val functions = mutableListOf<FunctionDecl>()

        while (!isAtEnd() && current().type != TokenType.RBRACE) {
            when (current().type) {
                TokenType.FUNCTION -> parseFunction()?.let { functions.add(it) }
                TokenType.CONSTRUCTOR -> constructor = parseConstructor()
                TokenType.RECEIVE -> parseSpecialFunction(isReceive = true)?.let { functions.add(it) }
                TokenType.FALLBACK -> parseSpecialFunction(isReceive = false)?.let { functions.add(it) }
                TokenType.MODIFIER -> parseModifier()?.let { modifiers.add(it) }
                TokenType.EVENT -> parseEvent()?.let { events.add(it) }
                TokenType.ERROR -> parseErrorDecl()?.let { errors.add(it) }
                TokenType.STRUCT -> parseStruct()?.let { structs.add(it) }
                TokenType.ENUM -> parseEnum()?.let { enums.add(it) }
                TokenType.SEMICOLON -> advance()
                else -> {
                    val stateVar = parseStateVar()
                    if (stateVar != null) {
                        stateVars.add(stateVar)
                    } else {
                        reportError("SOL101", "Unexpected token '${current().lexeme}' in contract '${nameTok.lexeme}'.", current())
                        synchronizeToMember()
                    }
                }
            }
        }

        expect(TokenType.RBRACE, "Expected '}' to close contract '${nameTok.lexeme}'.")

        return ContractDecl(
            kind = kind,
            name = nameTok.lexeme,
            baseContracts = bases,
            stateVars = stateVars,
            structs = structs,
            enums = enums,
            events = events,
            errors = errors,
            modifiers = modifiers,
            constructor = constructor,
            functions = functions,
            line = startTok.line
        )
    }

    private fun parseStateVar(): StateVarDecl? {
        val startTok = current()
        val typeName = parseTypeName() ?: return null
        var visibility = "internal"
        var isConstant = false
        var isImmutable = false

        while (true) {
            when (current().type) {
                TokenType.PUBLIC -> { visibility = "public"; advance() }
                TokenType.PRIVATE -> { visibility = "private"; advance() }
                TokenType.INTERNAL -> { visibility = "internal"; advance() }
                TokenType.CONSTANT -> { isConstant = true; advance() }
                TokenType.IMMUTABLE -> { isImmutable = true; advance() }
                TokenType.OVERRIDE -> advance()
                else -> break
            }
        }

        val nameTok = expect(TokenType.IDENTIFIER, "Expected state variable name after type '$typeName'.") ?: return null
        val initializer = if (match(TokenType.ASSIGN)) parseExpression() else null
        expect(TokenType.SEMICOLON, "Expected ';' after state variable '${nameTok.lexeme}'.")

        return StateVarDecl(
            typeName = typeName,
            name = nameTok.lexeme,
            visibility = visibility,
            isConstant = isConstant,
            isImmutable = isImmutable,
            initializer = initializer,
            line = startTok.line
        )
    }

    private fun parseTypeName(): String? {
        if (match(TokenType.MAPPING)) {
            expect(TokenType.LPAREN, "Expected '(' after 'mapping'.")
            val keyType = parseTypeName() ?: "uint256"
            // optional key name in Solidity 0.8.18+
            if (current().type == TokenType.IDENTIFIER) advance()
            expect(TokenType.FAT_ARROW, "Expected '=>' in mapping type.")
            val valueType = parseTypeName() ?: "uint256"
            if (current().type == TokenType.IDENTIFIER) advance()
            expect(TokenType.RPAREN, "Expected ')' to close mapping type.")
            return "mapping($keyType => $valueType)"
        }

        val tok = current()
        if (tok.type != TokenType.IDENTIFIER) return null
        advance()
        val sb = StringBuilder(tok.lexeme)
        if (tok.lexeme == "address" && match(TokenType.PAYABLE)) {
            sb.append(" payable")
        }
        while (match(TokenType.LBRACKET)) {
            sb.append("[")
            if (current().type == TokenType.NUMBER) {
                sb.append(advance().lexeme)
            }
            expect(TokenType.RBRACKET, "Expected ']' in array type.")
            sb.append("]")
        }
        return sb.toString()
    }

    private fun parseParamList(allowIndexed: Boolean = false): List<ParamDecl> {
        val params = mutableListOf<ParamDecl>()
        expect(TokenType.LPAREN, "Expected '(' for parameter list.")
        if (current().type != TokenType.RPAREN) {
            do {
                val typeName = parseTypeName() ?: break
                var indexed = false
                var dataLocation: String? = null
                while (true) {
                    when (current().type) {
                        TokenType.INDEXED -> { if (allowIndexed) indexed = true; advance() }
                        TokenType.MEMORY -> { dataLocation = "memory"; advance() }
                        TokenType.STORAGE -> { dataLocation = "storage"; advance() }
                        TokenType.CALLDATA -> { dataLocation = "calldata"; advance() }
                        else -> break
                    }
                }
                val name = if (current().type == TokenType.IDENTIFIER) advance().lexeme else ""
                params.add(ParamDecl(typeName, name, indexed, dataLocation))
            } while (match(TokenType.COMMA))
        }
        expect(TokenType.RPAREN, "Expected ')' to close parameter list.")
        return params
    }

    private fun parseStruct(): StructDecl? {
        val start = advance() // struct
        val nameTok = expect(TokenType.IDENTIFIER, "Expected struct name.") ?: return null
        expect(TokenType.LBRACE, "Expected '{' in struct '${nameTok.lexeme}'.")
        val fields = mutableListOf<ParamDecl>()
        while (!isAtEnd() && current().type != TokenType.RBRACE) {
            val typeName = parseTypeName() ?: break
            val fieldName = expect(TokenType.IDENTIFIER, "Expected struct field name.")?.lexeme ?: ""
            expect(TokenType.SEMICOLON, "Expected ';' after struct field.")
            fields.add(ParamDecl(typeName, fieldName))
        }
        expect(TokenType.RBRACE, "Expected '}' after struct '${nameTok.lexeme}'.")
        return StructDecl(nameTok.lexeme, fields, start.line)
    }

    private fun parseEnum(): EnumDecl? {
        val start = advance() // enum
        val nameTok = expect(TokenType.IDENTIFIER, "Expected enum name.") ?: return null
        expect(TokenType.LBRACE, "Expected '{' in enum '${nameTok.lexeme}'.")
        val values = mutableListOf<String>()
        while (!isAtEnd() && current().type != TokenType.RBRACE) {
            val v = expect(TokenType.IDENTIFIER, "Expected enum value.")
            if (v != null) values.add(v.lexeme)
            if (!match(TokenType.COMMA)) break
        }
        expect(TokenType.RBRACE, "Expected '}' after enum '${nameTok.lexeme}'.")
        return EnumDecl(nameTok.lexeme, values, start.line)
    }

    private fun parseEvent(): EventDecl? {
        val start = advance() // event
        val nameTok = expect(TokenType.IDENTIFIER, "Expected event name.") ?: return null
        val params = parseParamList(allowIndexed = true)
        match(TokenType.ANONYMOUS)
        expect(TokenType.SEMICOLON, "Expected ';' after event declaration.")
        return EventDecl(nameTok.lexeme, params, start.line)
    }

    private fun parseErrorDecl(): ErrorDecl? {
        val start = advance() // error
        val nameTok = expect(TokenType.IDENTIFIER, "Expected custom error name.") ?: return null
        val params = parseParamList()
        expect(TokenType.SEMICOLON, "Expected ';' after custom error declaration.")
        return ErrorDecl(nameTok.lexeme, params, start.line)
    }

    private fun parseModifier(): ModifierDecl? {
        val start = advance() // modifier
        val nameTok = expect(TokenType.IDENTIFIER, "Expected modifier name.") ?: return null
        val params = if (current().type == TokenType.LPAREN) parseParamList() else emptyList()
        match(TokenType.VIRTUAL)
        match(TokenType.OVERRIDE)
        val body = parseBlock()
        return ModifierDecl(nameTok.lexeme, params, body, start.line)
    }

    private fun parseConstructor(): ConstructorDecl {
        val start = advance() // constructor
        val params = parseParamList()
        var isPayable = false
        while (current().type in listOf(TokenType.PUBLIC, TokenType.INTERNAL, TokenType.PAYABLE)) {
            if (current().type == TokenType.PAYABLE) isPayable = true
            advance()
        }
        val body = parseBlock()
        return ConstructorDecl(params, isPayable, body, start.line)
    }

    private fun parseSpecialFunction(isReceive: Boolean): FunctionDecl {
        val start = advance()
        val params = parseParamList()
        var mutability = "nonpayable"
        while (current().type in listOf(TokenType.EXTERNAL, TokenType.PAYABLE, TokenType.VIRTUAL, TokenType.OVERRIDE)) {
            if (current().type == TokenType.PAYABLE) mutability = "payable"
            advance()
        }
        val body = if (current().type == TokenType.LBRACE) parseBlock() else { match(TokenType.SEMICOLON); emptyList() }
        return FunctionDecl(
            name = if (isReceive) "receive" else "fallback",
            params = params,
            visibility = "external",
            mutability = mutability,
            modifiers = emptyList(),
            returns = emptyList(),
            body = body,
            isReceive = isReceive,
            isFallback = !isReceive,
            line = start.line
        )
    }

    private fun parseFunction(): FunctionDecl? {
        val start = advance() // function
        val nameTok = expect(TokenType.IDENTIFIER, "Expected function name.") ?: return null
        val params = parseParamList()

        var visibility = "public"
        var mutability = "nonpayable"
        val modifiers = mutableListOf<ModifierCall>()
        var returns = emptyList<ParamDecl>()

        while (!isAtEnd() && current().type != TokenType.LBRACE && current().type != TokenType.SEMICOLON) {
            when (current().type) {
                TokenType.PUBLIC -> { visibility = "public"; advance() }
                TokenType.EXTERNAL -> { visibility = "external"; advance() }
                TokenType.INTERNAL -> { visibility = "internal"; advance() }
                TokenType.PRIVATE -> { visibility = "private"; advance() }
                TokenType.VIEW -> { mutability = "view"; advance() }
                TokenType.PURE -> { mutability = "pure"; advance() }
                TokenType.PAYABLE -> { mutability = "payable"; advance() }
                TokenType.VIRTUAL, TokenType.OVERRIDE -> advance()
                TokenType.RETURNS -> {
                    advance()
                    returns = parseParamList()
                }
                TokenType.IDENTIFIER -> {
                    val modName = advance().lexeme
                    val modArgs = if (current().type == TokenType.LPAREN) parseCallArgs() else emptyList()
                    modifiers.add(ModifierCall(modName, modArgs))
                }
                else -> break
            }
        }

        val body = if (current().type == TokenType.LBRACE) {
            parseBlock()
        } else {
            expect(TokenType.SEMICOLON, "Expected '{' or ';' in function '${nameTok.lexeme}'.")
            emptyList()
        }

        return FunctionDecl(
            name = nameTok.lexeme,
            params = params,
            visibility = visibility,
            mutability = mutability,
            modifiers = modifiers,
            returns = returns,
            body = body,
            line = start.line
        )
    }

    private fun parseBlock(): List<Stmt> {
        expect(TokenType.LBRACE, "Expected '{'.")
        val stmts = mutableListOf<Stmt>()
        while (!isAtEnd() && current().type != TokenType.RBRACE) {
            parseStatement()?.let { stmts.add(it) }
        }
        expect(TokenType.RBRACE, "Expected '}'.")
        return stmts
    }

    private fun parseStatement(): Stmt? {
        val tok = current()
        return when (tok.type) {
            TokenType.LBRACE -> Stmt.BlockStmt(parseBlock(), tok.line)
            TokenType.UNCHECKED -> {
                advance()
                Stmt.BlockStmt(parseBlock(), tok.line)
            }
            TokenType.IF -> parseIfStmt()
            TokenType.WHILE -> parseWhileStmt()
            TokenType.FOR -> parseForStmt()
            TokenType.RETURN -> parseReturnStmt()
            TokenType.REQUIRE -> parseRequireStmt()
            TokenType.ASSERT -> parseAssertStmt()
            TokenType.REVERT -> parseRevertStmt()
            TokenType.EMIT -> parseEmitStmt()
            TokenType.DELETE -> {
                advance()
                val target = parseExpression()
                expect(TokenType.SEMICOLON, "Expected ';' after delete statement.")
                Stmt.DeleteStmt(target, tok.line)
            }
            TokenType.SEMICOLON -> { advance(); null }
            TokenType.IDENTIFIER -> {
                if (tok.lexeme == "_" && peek(1)?.type == TokenType.SEMICOLON) {
                    advance()
                    advance()
                    Stmt.PlaceholderStmt(tok.line)
                } else if (looksLikeVarDecl()) {
                    parseVarDeclStmt(consumeSemicolon = true)
                } else {
                    parseSimpleStmt(consumeSemicolon = true)
                }
            }
            else -> parseSimpleStmt(consumeSemicolon = true)
        }
    }

    private fun looksLikeVarDecl(): Boolean {
        val first = current()
        if (first.type != TokenType.IDENTIFIER) return false
        var scan = idx + 1
        // Skip optional "payable" after address
        if (first.lexeme == "address" && scan < tokens.size && tokens[scan].type == TokenType.PAYABLE) scan++
        // Skip optional array brackets []
        while (scan + 1 < tokens.size && tokens[scan].type == TokenType.LBRACKET && tokens[scan + 1].type == TokenType.RBRACKET) {
            scan += 2
        }
        // Skip memory/storage/calldata
        if (scan < tokens.size && tokens[scan].type in listOf(TokenType.MEMORY, TokenType.STORAGE, TokenType.CALLDATA)) {
            scan++
        }
        return scan < tokens.size && tokens[scan].type == TokenType.IDENTIFIER
    }

    private fun parseVarDeclStmt(consumeSemicolon: Boolean): Stmt.VarDeclStmt {
        val startLine = current().line
        val typeName = parseTypeName() ?: "uint256"
        if (current().type in listOf(TokenType.MEMORY, TokenType.STORAGE, TokenType.CALLDATA)) advance()
        val nameTok = expect(TokenType.IDENTIFIER, "Expected variable name.")
        val init = if (match(TokenType.ASSIGN)) parseExpression() else null
        if (consumeSemicolon) expect(TokenType.SEMICOLON, "Expected ';' after variable declaration.")
        return Stmt.VarDeclStmt(typeName, nameTok?.lexeme ?: "_", init, startLine)
    }

    private fun parseSimpleStmt(consumeSemicolon: Boolean): Stmt {
        val startLine = current().line
        val expr = parseExpression()
        val stmt = when (current().type) {
            TokenType.ASSIGN -> {
                advance()
                val value = parseExpression()
                Stmt.AssignStmt(expr, value, startLine)
            }
            TokenType.PLUS_ASSIGN, TokenType.MINUS_ASSIGN, TokenType.STAR_ASSIGN, TokenType.SLASH_ASSIGN -> {
                val op = advance().lexeme
                val value = parseExpression()
                Stmt.AugAssignStmt(expr, op, value, startLine)
            }
            else -> Stmt.ExprStmt(expr, startLine)
        }
        if (consumeSemicolon) expect(TokenType.SEMICOLON, "Expected ';' after statement.")
        return stmt
    }

    private fun parseIfStmt(): Stmt.IfStmt {
        val start = advance()
        expect(TokenType.LPAREN, "Expected '(' after 'if'.")
        val cond = parseExpression()
        expect(TokenType.RPAREN, "Expected ')' after if condition.")
        val thenBranch = if (current().type == TokenType.LBRACE) parseBlock() else listOfNotNull(parseStatement())
        val elseBranch = if (match(TokenType.ELSE)) {
            if (current().type == TokenType.LBRACE) parseBlock() else listOfNotNull(parseStatement())
        } else emptyList()
        return Stmt.IfStmt(cond, thenBranch, elseBranch, start.line)
    }

    private fun parseWhileStmt(): Stmt.WhileStmt {
        val start = advance()
        expect(TokenType.LPAREN, "Expected '(' after 'while'.")
        val cond = parseExpression()
        expect(TokenType.RPAREN, "Expected ')' after while condition.")
        val body = if (current().type == TokenType.LBRACE) parseBlock() else listOfNotNull(parseStatement())
        return Stmt.WhileStmt(cond, body, start.line)
    }

    private fun parseForStmt(): Stmt.ForStmt {
        val start = advance()
        expect(TokenType.LPAREN, "Expected '(' after 'for'.")
        val init = if (current().type == TokenType.SEMICOLON) {
            advance(); null
        } else if (looksLikeVarDecl()) {
            parseVarDeclStmt(consumeSemicolon = true)
        } else {
            parseSimpleStmt(consumeSemicolon = true)
        }
        val cond = if (current().type == TokenType.SEMICOLON) null else parseExpression()
        expect(TokenType.SEMICOLON, "Expected ';' in for-loop.")
        val update = if (current().type == TokenType.RPAREN) null else parseSimpleStmt(consumeSemicolon = false)
        expect(TokenType.RPAREN, "Expected ')' in for-loop.")
        val body = if (current().type == TokenType.LBRACE) parseBlock() else listOfNotNull(parseStatement())
        return Stmt.ForStmt(init, cond, update, body, start.line)
    }

    private fun parseReturnStmt(): Stmt.ReturnStmt {
        val start = advance()
        val values = mutableListOf<Expr>()
        if (current().type != TokenType.SEMICOLON) {
            if (isReturnTuple()) {
                advance() // (
                if (current().type != TokenType.RPAREN) {
                    do { values.add(parseExpression()) } while (match(TokenType.COMMA))
                }
                expect(TokenType.RPAREN, "Expected ')' after return tuple.")
            } else {
                values.add(parseExpression())
            }
        }
        expect(TokenType.SEMICOLON, "Expected ';' after return statement.")
        return Stmt.ReturnStmt(values, start.line)
    }

    private fun isReturnTuple(): Boolean {
        if (current().type != TokenType.LPAREN) return false
        var depth = 0
        var scan = idx
        var hasTopLevelComma = false
        while (scan < tokens.size) {
            when (tokens[scan].type) {
                TokenType.LPAREN -> depth++
                TokenType.RPAREN -> {
                    depth--
                    if (depth == 0) {
                        val after = tokens.getOrNull(scan + 1)?.type
                        return hasTopLevelComma && after == TokenType.SEMICOLON
                    }
                }
                TokenType.COMMA -> if (depth == 1) hasTopLevelComma = true
                TokenType.EOF -> return false
                else -> {}
            }
            scan++
        }
        return false
    }

    private fun parseRequireStmt(): Stmt.RequireStmt {
        val start = advance()
        expect(TokenType.LPAREN, "Expected '(' after 'require'.")
        val cond = parseExpression()
        val reason = if (match(TokenType.COMMA)) parseExpression() else null
        expect(TokenType.RPAREN, "Expected ')' after require arguments.")
        expect(TokenType.SEMICOLON, "Expected ';' after require statement.")
        return Stmt.RequireStmt(cond, reason, start.line)
    }

    private fun parseAssertStmt(): Stmt.AssertStmt {
        val start = advance()
        expect(TokenType.LPAREN, "Expected '(' after 'assert'.")
        val cond = parseExpression()
        expect(TokenType.RPAREN, "Expected ')' after assert condition.")
        expect(TokenType.SEMICOLON, "Expected ';' after assert statement.")
        return Stmt.AssertStmt(cond, start.line)
    }

    private fun parseRevertStmt(): Stmt.RevertStmt {
        val start = advance()
        var errorName: String? = null
        var reason: Expr? = null
        if (current().type == TokenType.LPAREN) {
            advance()
            if (current().type != TokenType.RPAREN) reason = parseExpression()
            expect(TokenType.RPAREN, "Expected ')' after revert.")
        } else if (current().type == TokenType.IDENTIFIER) {
            errorName = advance().lexeme
            if (current().type == TokenType.LPAREN) {
                val args = parseCallArgs()
                reason = args.firstOrNull()
            }
        }
        expect(TokenType.SEMICOLON, "Expected ';' after revert.")
        return Stmt.RevertStmt(errorName, reason, start.line)
    }

    private fun parseEmitStmt(): Stmt.EmitStmt {
        val start = advance()
        val eventName = expect(TokenType.IDENTIFIER, "Expected event name after 'emit'.")?.lexeme ?: ""
        val args = parseCallArgs()
        expect(TokenType.SEMICOLON, "Expected ';' after emit statement.")
        return Stmt.EmitStmt(eventName, args, start.line)
    }

    private fun parseExpression(): Expr = parseTernary()

    private fun parseTernary(): Expr {
        val expr = parseOr()
        if (match(TokenType.QUESTION)) {
            val thenExpr = parseExpression()
            expect(TokenType.COLON, "Expected ':' in ternary expression.")
            val elseExpr = parseExpression()
            return Expr.TernaryExpr(expr, thenExpr, elseExpr, expr.line)
        }
        return expr
    }

    private fun parseOr(): Expr {
        var left = parseAnd()
        while (match(TokenType.OR_OR)) {
            val right = parseAnd()
            left = Expr.BinaryExpr(left, "||", right, left.line)
        }
        return left
    }

    private fun parseAnd(): Expr {
        var left = parseEquality()
        while (match(TokenType.AND_AND)) {
            val right = parseEquality()
            left = Expr.BinaryExpr(left, "&&", right, left.line)
        }
        return left
    }

    private fun parseEquality(): Expr {
        var left = parseComparison()
        while (current().type == TokenType.EQ || current().type == TokenType.NEQ) {
            val op = advance().lexeme
            val right = parseComparison()
            left = Expr.BinaryExpr(left, op, right, left.line)
        }
        return left
    }

    private fun parseComparison(): Expr {
        var left = parseBitwise()
        while (current().type in listOf(TokenType.LT, TokenType.LTE, TokenType.GT, TokenType.GTE)) {
            val op = advance().lexeme
            val right = parseBitwise()
            left = Expr.BinaryExpr(left, op, right, left.line)
        }
        return left
    }

    private fun parseBitwise(): Expr {
        var left = parseAdditive()
        while (current().type in listOf(TokenType.AMP, TokenType.PIPE, TokenType.CARET, TokenType.SHL, TokenType.SHR)) {
            val op = advance().lexeme
            val right = parseAdditive()
            left = Expr.BinaryExpr(left, op, right, left.line)
        }
        return left
    }

    private fun parseAdditive(): Expr {
        var left = parseMultiplicative()
        while (current().type == TokenType.PLUS || current().type == TokenType.MINUS) {
            val op = advance().lexeme
            val right = parseMultiplicative()
            left = Expr.BinaryExpr(left, op, right, left.line)
        }
        return left
    }

    private fun parseMultiplicative(): Expr {
        var left = parsePower()
        while (current().type in listOf(TokenType.STAR, TokenType.SLASH, TokenType.PERCENT)) {
            val op = advance().lexeme
            val right = parsePower()
            left = Expr.BinaryExpr(left, op, right, left.line)
        }
        return left
    }

    private fun parsePower(): Expr {
        var left = parseUnary()
        if (match(TokenType.POWER)) {
            val right = parsePower()
            left = Expr.BinaryExpr(left, "**", right, left.line)
        }
        return left
    }

    private fun parseUnary(): Expr {
        val tok = current()
        if (tok.type in listOf(TokenType.BANG, TokenType.MINUS, TokenType.TILDE, TokenType.PLUS_PLUS, TokenType.MINUS_MINUS)) {
            advance()
            return Expr.UnaryExpr(tok.lexeme, parseUnary(), isPostfix = false, line = tok.line)
        }
        return parsePostfix()
    }

    private fun parsePostfix(): Expr {
        var expr = parsePrimary()
        while (true) {
            expr = when (current().type) {
                TokenType.DOT -> {
                    advance()
                    val member = if (current().type == TokenType.IDENTIFIER || current().type == TokenType.PAYABLE) {
                        advance().lexeme
                    } else {
                        reportError("SOL102", "Expected member name after '.'.", current())
                        ""
                    }
                    Expr.MemberAccess(expr, member, expr.line)
                }
                TokenType.LBRACKET -> {
                    advance()
                    val index = parseExpression()
                    expect(TokenType.RBRACKET, "Expected ']' after index expression.")
                    Expr.IndexAccess(expr, index, expr.line)
                }
                TokenType.LPAREN -> {
                    val args = parseCallArgs()
                    Expr.CallExpr(expr, args, expr.line)
                }
                TokenType.PLUS_PLUS, TokenType.MINUS_MINUS -> {
                    val op = advance().lexeme
                    Expr.UnaryExpr(op, expr, isPostfix = true, line = expr.line)
                }
                else -> break
            }
        }
        return expr
    }

    private fun parseCallArgs(): List<Expr> {
        val args = mutableListOf<Expr>()
        expect(TokenType.LPAREN, "Expected '(' for call arguments.")
        if (current().type != TokenType.RPAREN) {
            do {
                args.add(parseExpression())
            } while (match(TokenType.COMMA))
        }
        expect(TokenType.RPAREN, "Expected ')' after call arguments.")
        return args
    }

    private fun parsePrimary(): Expr {
        val tok = current()
        return when (tok.type) {
            TokenType.NUMBER, TokenType.HEX_NUMBER -> {
                advance()
                val unit = if (current().type == TokenType.IDENTIFIER && current().lexeme in UNITS) {
                    advance().lexeme
                } else null
                Expr.IntLiteral(tok.lexeme, unit, tok.line)
            }
            TokenType.TRUE -> { advance(); Expr.BoolLiteral(true, tok.line) }
            TokenType.FALSE -> { advance(); Expr.BoolLiteral(false, tok.line) }
            TokenType.STRING_LITERAL -> { advance(); Expr.StringLiteral(tok.lexeme, tok.line) }
            TokenType.NEW -> {
                advance()
                val name = expect(TokenType.IDENTIFIER, "Expected contract name after 'new'.")?.lexeme ?: ""
                val args = if (current().type == TokenType.LPAREN) parseCallArgs() else emptyList()
                Expr.NewExpr(name, args, tok.line)
            }
            TokenType.PAYABLE -> {
                advance()
                Expr.Identifier("payable", tok.line)
            }
            TokenType.IDENTIFIER -> {
                advance()
                Expr.Identifier(tok.lexeme, tok.line)
            }
            TokenType.LPAREN -> {
                advance()
                val inner = parseExpression()
                expect(TokenType.RPAREN, "Expected ')' after parenthesized expression.")
                inner
            }
            else -> {
                reportError("SOL103", "Unexpected token '${tok.lexeme}' in expression.", tok)
                advance()
                Expr.IntLiteral("0", null, tok.line)
            }
        }
    }

    private fun synchronizeToMember() {
        while (!isAtEnd()) {
            val t = current().type
            if (t == TokenType.SEMICOLON) {
                advance()
                return
            }
            if (t in listOf(
                    TokenType.FUNCTION, TokenType.CONSTRUCTOR, TokenType.MODIFIER,
                    TokenType.EVENT, TokenType.ERROR, TokenType.STRUCT, TokenType.ENUM, TokenType.RBRACE
                )
            ) {
                return
            }
            advance()
        }
    }

    private fun current(): Token = tokens[minOf(idx, tokens.lastIndex)]
    private fun peek(offset: Int): Token? = tokens.getOrNull(idx + offset)
    private fun isAtEnd(): Boolean = current().type == TokenType.EOF
    private fun advance(): Token {
        val t = current()
        if (idx < tokens.lastIndex) idx++
        return t
    }

    private fun match(type: TokenType): Boolean {
        if (current().type == type) {
            advance()
            return true
        }
        return false
    }

    private fun expect(type: TokenType, message: String): Token? {
        if (current().type == type) return advance()
        reportError("SOL104", "$message Found '${current().lexeme}'.", current())
        return null
    }

    private fun reportError(code: String, message: String, token: Token) {
        diagnostics.add(
            CompilerDiagnostic(
                severity = DiagnosticSeverity.ERROR,
                code = code,
                message = message,
                line = token.line,
                column = token.column
            )
        )
    }

    companion object {
        private val UNITS = setOf("wei", "gwei", "ether", "seconds", "minutes", "hours", "days", "weeks")
    }
}
