package com.byeolnaerim.watch.route;


import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.HashSet;
import com.github.javaparser.ast.body.VariableDeclarator;
import com.github.javaparser.ast.expr.AssignExpr;
import com.github.javaparser.ast.expr.BinaryExpr;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import com.byeolnaerim.watch.AbstractWatcher;
import com.byeolnaerim.watch.ProjectDefaults;
import com.byeolnaerim.watch.ProjectDefaults.JavaLevel;
import com.byeolnaerim.watch.RouteUtil;
import com.github.javaparser.JavaParser;
import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.StaticJavaParser;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.ImportDeclaration;
import com.github.javaparser.ast.Modifier;
import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.NodeList;
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import com.github.javaparser.ast.body.FieldDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.body.Parameter;
import com.github.javaparser.ast.expr.ClassExpr;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.expr.FieldAccessExpr;
import com.github.javaparser.ast.expr.LambdaExpr;
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.ast.expr.MethodReferenceExpr;
import com.github.javaparser.ast.expr.Name;
import com.github.javaparser.ast.expr.NameExpr;
import com.github.javaparser.ast.expr.StringLiteralExpr;
import com.github.javaparser.ast.stmt.BlockStmt;
import com.github.javaparser.ast.stmt.ReturnStmt;
import com.github.javaparser.ast.type.ClassOrInterfaceType;
import com.github.javaparser.ast.type.UnknownType;
import com.github.javaparser.printer.lexicalpreservation.LexicalPreservingPrinter;
import com.github.javaparser.symbolsolver.JavaSymbolSolver;
import com.github.javaparser.symbolsolver.resolution.typesolvers.CombinedTypeSolver;
import com.github.javaparser.symbolsolver.resolution.typesolvers.JavaParserTypeSolver;
import com.github.javaparser.symbolsolver.resolution.typesolvers.ReflectionTypeSolver;
import reactor.core.publisher.Mono;


/**
 * Generates and updates handler classes from router definitions.
 * <p>This watcher scans router sources, detects {@code RouterFunction<ServerResponse>}
 * methods, generates missing handler classes and methods, patches handler references,
 * and injects missing handler parameters and imports into router methods.</p>
 * HandlerGenerator는 라우터 패키지(여러 Router 클래스)를 스캔하여
 * 라우트 경로에 따라 핸들러 클래스를 자동 생성/업데이트하고
 * 라우터의 핸들러 참조를 보정합니다.
 */
public class HandlerGenerator extends AbstractWatcher {

	/**
	 * Describes a static import to be added to generated handler source files.
	 */
	public static final class StaticImportSpec {

		private final Class<?> type;

		private final String member; // "*" 사용시 와일드카드

		private final boolean wildcard;

		private StaticImportSpec(
									Class<?> type,
									String member,
									boolean wildcard
		) {

			this.type = type;
			this.member = member;
			this.wildcard = wildcard;

		}

		/**
		 * Creates a non-wildcard static import specification.
		 *
		 * @param type
		 *            the declaring type
		 * @param member
		 *            the static member name
		 * 
		 * @return a new static import specification
		 */
		public static StaticImportSpec of(
			Class<?> type, String member
		) {

			return new StaticImportSpec( type, member, false );

		}

		/**
		 * Creates a wildcard static import specification.
		 *
		 * @param type
		 *            the declaring type
		 * 
		 * @return a new wildcard static import specification
		 */
		public static StaticImportSpec wildcard(
			Class<?> type
		) {

			return new StaticImportSpec( type, "*", true );

		}

		/** get type */
		public Class<?> type() {

			return type;

		}

		/** get member */
		public String member() {

			return member;

		}

		/** get wildcard */
		public boolean wildcard() {

			return wildcard;

		}

	}

	/**
	 * Immutable configuration for {@link HandlerGenerator}.
	 */
	public static final class Config {

		private String rootPath; // slash ex) src/main/java

		private final String routerPackage; // dot ex) com.byeolnaerim.web.route

		private final boolean scanWholeProject; // true면 rootPath 전체 스캔

		private final String handlerPackage; // dot ex) com.byeolnaerim.web.handler

		private final String handlerOutputDir; // slash ex) src/main/java/com/npl/auction/platform/web/handler/

		private final List<Class<?>> autoinjectionHandlerRequiredImports;

		private final List<StaticImportSpec> autoinjectionHandlerRequiredImportsStatic;

		private final List<Class<?>> autoinjectionHandlerAnnotations;

		private Config(
						Builder b
		) {

			this.rootPath = b.rootPath.replace( '\\', '/' ).replace( '.', '/' );
			this.routerPackage = b.routerPackage.replace( '\\', '/' ).replace( '/', '.' );
			this.scanWholeProject = b.scanWholeProject;
			this.handlerPackage = b.handlerPackage.replace( '\\', '/' ).replace( '/', '.' );
			this.handlerOutputDir = b.handlerOutputDir.replace( '\\', '/' ).replace( '.', '/' );
			this.autoinjectionHandlerRequiredImports = List.copyOf( b.autoInjectionHandlerRequiredImports );
			this.autoinjectionHandlerRequiredImportsStatic = List.copyOf( b.autoInjectionHandlerRequiredImportsStatic );
			this.autoinjectionHandlerAnnotations = List.copyOf( b.autoInjectionHandlerAnnotations );

		}

		/** get rootPath */
		public String rootPath() {

			return rootPath;

		}

		/** get routerPackage */
		public String routerPackage() {

			return routerPackage;

		}

		/** get scanWholeProject */
		public boolean scanWholeProject() {

			return scanWholeProject;

		}

		/** get handlerPackage */
		public String handlerPackage() {

			return handlerPackage;

		}

		/** get handlerOutputDir */
		public String handlerOutputDir() {

			return handlerOutputDir;

		}

		/**
		 * Returns the router source directory derived from the configured root path and router package.
		 *
		 * @return the router source directory path
		 */
		public String routerDir() {

			return rootPath + "/" + routerPackage.replace( '.', '/' ) + "/";

		}

		/** get autoinjectionHandlerRequiredImports */
		public List<Class<?>> autoinjectionHandlerRequiredImports() {

			return autoinjectionHandlerRequiredImports;

		}

		/** get autoinjectionHandlerRequiredImportsStatic */
		public List<StaticImportSpec> autoinjectionHandlerRequiredImportsStatic() {

			return autoinjectionHandlerRequiredImportsStatic;

		}

		/** get autoinjectionHandlerAnnotations */
		public List<Class<?>> autoinjectionHandlerAnnotations() {

			return autoinjectionHandlerAnnotations;

		}

		/**
		 * Creates a new handler-generator configuration builder.
		 *
		 * @return a new builder
		 */
		public static Builder builder() {

			return new Builder();

		}

		/**
		 * Builder for {@link HandlerGenerator.Config}.
		 * <p>This builder controls where router sources are scanned from,
		 * where generated handlers are written, and which imports are injected
		 * into generated handler classes.</p>
		 */
		public static final class Builder {

			private String rootPath = ProjectDefaults.SRC_MAIN_JAVA;

			private String routerPackage = ProjectDefaults.ROUTER_PACKAGE;

			private boolean scanWholeProject = false;

			private String handlerPackage = ProjectDefaults.HANDLER_PACKAGE;

			private String handlerOutputDir = ProjectDefaults.HANDLER_OUTPUT_DIR;

			private final List<Class<?>> autoInjectionHandlerRequiredImports = new ArrayList<>(
				List
					.of(
						org.springframework.beans.factory.annotation.Autowired.class,
						org.springframework.http.MediaType.class,
						org.springframework.web.reactive.function.server.ServerRequest.class,
						org.springframework.web.reactive.function.server.ServerResponse.class,
						reactor.core.publisher.Mono.class
					)
			);

			private final List<Class<?>> autoInjectionHandlerAnnotations = new ArrayList<>();

			private final List<StaticImportSpec> autoInjectionHandlerRequiredImportsStatic = new ArrayList<>(
				List
					.of(
						StaticImportSpec.of( org.springframework.web.reactive.function.server.ServerResponse.class, "ok" )
					)
			);

			/**
			 * Sets the source root path to scan.
			 *
			 * @param v
			 *            the source root path
			 * 
			 * @return this builder
			 */
			public Builder rootPath(
				String v
			) {

				this.rootPath = v;
				return this;

			}

			/**
			 * Sets the router package to scan.
			 *
			 * @param v
			 *            the router package
			 * 
			 * @return this builder
			 */
			public Builder routerPackage(
				String v
			) {

				this.routerPackage = v;
				return this;

			}

			/**
			 * Sets whether the entire source root should be scanned instead of only the router package.
			 *
			 * @param v
			 *            {@code true} to scan the whole project
			 * 
			 * @return this builder
			 */
			public Builder scanWholeProject(
				boolean v
			) {

				this.scanWholeProject = v;
				return this;

			}

			/**
			 * Sets the package of generated handler classes.
			 *
			 * @param v
			 *            the handler package
			 * 
			 * @return this builder
			 */
			public Builder handlerPackage(
				String v
			) {

				this.handlerPackage = v;
				return this;

			}

			/**
			 * Sets the output directory where generated handler source files are written.
			 *
			 * @param v
			 *            the handler output directory
			 * 
			 * @return this builder
			 */
			public Builder handlerOutputDir(
				String v
			) {

				this.handlerOutputDir = v;
				return this;

			}

			/**
			 * Adds a regular import to generated handler classes.
			 *
			 * @param clazz
			 *            the imported type
			 * 
			 * @return this builder
			 */
			public Builder addAutoImport(
				Class<?> clazz
			) {

				this.autoInjectionHandlerRequiredImports.add( clazz );
				return this;

			}

			/**
			 * Replaces the regular imports used for generated handler classes.
			 *
			 * @param classes
			 *            the imported types
			 * 
			 * @return this builder
			 */
			public Builder autoImports(
				List<Class<?>> classes
			) {

				this.autoInjectionHandlerRequiredImports.clear();
				this.autoInjectionHandlerRequiredImports.addAll( classes );
				return this;

			}

			/**
			 * Adds an annotation to generated handler classes.
			 *
			 * @param annotationType
			 *            the annotation type
			 *
			 * @return this builder
			 */
			public Builder addAutoAnnotation(
				Class<?> annotationType
			) {

				this.autoInjectionHandlerAnnotations.add( annotationType );
				return this;

			}

			/**
			 * Adds a static import to generated handler classes.
			 *
			 * @param spec
			 *            the static import specification
			 *
			 * @return this builder
			 */
			public Builder addStaticAutoImport(
				StaticImportSpec spec
			) {

				this.autoInjectionHandlerRequiredImportsStatic.add( spec );
				return this;

			}

			/**
			 * Replaces the static imports used for generated handler classes.
			 *
			 * @param specs
			 *            the static import specifications
			 * 
			 * @return this builder
			 */
			public Builder staticAutoImports(
				List<StaticImportSpec> specs
			) {

				this.autoInjectionHandlerRequiredImportsStatic.clear();
				this.autoInjectionHandlerRequiredImportsStatic.addAll( specs );
				return this;

			}

			/**
			 * Builds an immutable {@link Config} instance.
			 *
			 * @return the built configuration
			 */
			public Config build() {

				return new Config( this );

			}

		}

	}

	private final Config config;

	/**
	 * ✅ 인스턴스 파서 (JAVA_21 + 심볼 리졸버)
	 */
	private final JavaParser javaParser;

	/**
	 * Creates a new handler generator.
	 * <p>This constructor prepares the JavaParser configuration, symbol solver,
	 * and output directories used for router parsing and handler source updates.</p>
	 *
	 * @param config
	 *            the generator configuration
	 * 
	 * @throws IOException
	 *             if the output directory cannot be prepared
	 */
	public HandlerGenerator(
							Config config
	) throws IOException {

		this.config = config;

		Files.createDirectories( Paths.get( config.handlerOutputDir() ) );

		ParserConfiguration pc = new ParserConfiguration()
			.setLanguageLevel( JavaLevel.resolve( config.rootPath() ) ) // ★ 동적 감지 적용
			.setAttributeComments( false );

		CombinedTypeSolver typeSolver = new CombinedTypeSolver(
			new ReflectionTypeSolver( false )
		);

		try {
			typeSolver.add( new JavaParserTypeSolver( Paths.get( config.rootPath() ) ) );

		} catch (Exception ignore) { /* 루트 없으면 스킵 */ }

		pc.setSymbolResolver( new JavaSymbolSolver( typeSolver ) );
		this.javaParser = new JavaParser( pc );

		StaticJavaParser.setConfiguration( pc ); // static 헬퍼와 일치

	}

	/**
	 * Executes a single handler generation pass.
	 *
	 * @return a {@link Mono} emitting {@code true} if any router or handler source was changed
	 */
	@Override
	public Mono<Boolean> runGenerateTask() {

		return Mono.fromCallable( this::generateFiles );

	}

	/** 감시 루트: 라우터 패키지(또는 프로젝트 전체) */
	@Override
	protected Path root() {

		return Paths.get( config.scanWholeProject ? config.rootPath : config.routerDir() );

	}

	/**
	 * Starts watching the configured router source root.
	 */
	@Override
	public void startWatching() {

		try {
			super.start();

		} catch (IOException e) {
			throw new RuntimeException( e );

		}

	}

	/**
	 * Scans router source files and generates or updates corresponding handler code.
	 * 라우터 패키지(또는 전체) 스캔 → 핸들러 생성/업데이트 & 라우터 보정
	 * 
	 * @return {@code true} if any source file was changed
	 */
	public boolean generateFiles() {

		try {
			boolean anyChanged = false;
			List<Path> routerFiles = listRouterJavaFiles();

			for (Path file : routerFiles) {
				anyChanged |= processRouterFile( file );

			}

			return anyChanged;

		} catch (Exception e) {
			e.printStackTrace();
			return false;

		}

	}

	/** ROUTER_DIR(or ROOT_PATH) 아래 모든 .java 나열 */
	private List<Path> listRouterJavaFiles() throws IOException {

		Path base = Paths.get( config.scanWholeProject ? config.rootPath : config.routerDir() );
		if (! Files.exists( base ))
			return List.of();

		try (Stream<Path> s = Files.walk( base )) {
			return s.filter( p -> p.toString().endsWith( ".java" ) ).collect( Collectors.toList() );

		}

	}

	private boolean processRouterFile(
		Path routerPath
	) {

		boolean anyChanged = false;

		try (InputStream in = Files.newInputStream( routerPath )) {
			// 기존: StaticJavaParser.parse(in) —> 변경: javaParser.parse(in)
			CompilationUnit cu = javaParser
				.parse( in )
				.getResult()
				.orElseThrow( () -> new IllegalStateException( "Parse failed: " + routerPath ) );
			LexicalPreservingPrinter.setup( cu );

			for (ClassOrInterfaceDeclaration clazz : cu.findAll( ClassOrInterfaceDeclaration.class )) {

				for (MethodDeclaration method : clazz.getMethods()) {
					if (! isRouterFunctionReturnType( method ))
						continue;
					BlockStmt body = method.getBody().orElse( null );
					if (body == null)
						continue;

					// A) return null; 스캐폴딩은 유지
					body.findFirst( ReturnStmt.class ).ifPresent( returnStmt -> {
						Optional<Expression> returnedExprOpt = returnStmt.getExpression();

						if (returnedExprOpt.isEmpty() || isNullLiteral( returnedExprOpt.get() )) {
							String methodName = method.getNameAsString();
							String pathForNesting = RouteUtil.convertMethodNameToPath( methodName );
							MethodCallExpr routerReturnValue = createRouteNestInvocation( pathForNesting );
							returnStmt.setExpression( routerReturnValue );
							System.out.println( "[Scaffold] " + clazz.getNameAsString() + "#" + methodName );

						}

					} );

					Map<String, List<RouteMapping>> groups = new LinkedHashMap<>();
					for (MethodCallExpr call : body.findAll( MethodCallExpr.class )) {
						String prefix = groupPath( call );
						if (prefix != null && call.getNameAsString().equals( "nest" ) && enclosingGroup( call ) == null) {
							groups.computeIfAbsent( convertPathToMethodName( prefix ), key -> new ArrayList<>() );
						}
						var mapping = routeMapping( call );
						if (mapping == null || !(mapping.isHandlerNull() || mapping.isLambdaNullReturn())) continue;
						String root = enclosingGroup( call );
						String name = root == null ? method.getNameAsString() : convertPathToMethodName( root );
						groups.computeIfAbsent( name, key -> new ArrayList<>() ).add( mapping );
					}

					for (var group : groups.entrySet()) {
						String defaultName = group.getKey() + "Handler";
						String className = capitalizeFirst( defaultName );
						String targetHandlerPackage = resolveTargetHandlerPackage( cu );
						var parameter = method.getParameters().stream()
							.filter( p -> p.getTypeAsString().equals( className )
								|| p.getTypeAsString().equals( targetHandlerPackage + "." + className ) ).findFirst();
						String classVariableName = parameter.map( Parameter::getNameAsString ).orElse( defaultName );
						List<RouteMapping> routeMappings = group.getValue();
						// 구버전 동일: 무조건 클래스 스켈레톤 보장
						anyChanged |= generateOrUpdateHandlerClass( className, null, targetHandlerPackage );

						// 각 엔드포인트 보정(핸들러 null이거나 null 반환 람다일 때만)
						routeMappings.forEach( e -> {
							String methodName = convertPathToMethodName( e.path )
								.trim()
								.replaceAll( "\\{[^}]*\\}", "" );
							int handlerIdx = e.httpMethod.getArguments().size() - 1;

							if (methodName.isBlank()) {

								if (e.isHandlerNull() || e.isLambdaNullReturn()) {
									e.httpMethod
										.setArgument(
											handlerIdx,
											StaticJavaParser
												.parseExpression(
													"request -> { return org.springframework.web.reactive.function.server.ServerResponse.ok().bodyValue(\"\"); }"
												)
										);

								}

							} else if (e.isHandlerNull() || e.isLambdaNullReturn()) {
								generateOrUpdateHandlerClass( className, methodName, targetHandlerPackage );
								e.httpMethod
									.setArgument(
										handlerIdx,
										new MethodReferenceExpr( new NameExpr( classVariableName ), NodeList.nodeList(), methodName )
									);

							}

						} );

						// 구버전 동일: 파라미터 주입(없으면 추가)
						if (parameter.isEmpty()) {
							method.addParameter( className, classVariableName );
							cu.addImport( targetHandlerPackage + "." + className );

						}

					}
					anyChanged |= saveFileWithFormatting( routerPath, cu );

				}

			}

		} catch (Exception e) {
			System.err.println( "Error processing router file: " + routerPath );
			e.printStackTrace();

		}

		return anyChanged;

	}

	/** 핸들러 클래스 생성/업데이트 (파일 존재 시 javaParser로 파싱) */
	private boolean generateOrUpdateHandlerClass(
		String handlerClassName, String handlerMethodName, String targetHandlerPackage
	) {

		File handlerFile = findHandlerFile( handlerClassName, targetHandlerPackage )
			.orElseGet( () -> handlerFileForPackage( handlerClassName, targetHandlerPackage ).toFile() );
		CompilationUnit handlerCU;
		ClassOrInterfaceDeclaration handlerClass = null;
		boolean changed = false;

		try {

			if (handlerFile.exists()) {

				try (InputStream in = Files.newInputStream( handlerFile.toPath() )) {
					handlerCU = javaParser
						.parse( in )
						.getResult()
						.orElseThrow( () -> new IllegalStateException( "Parse failed: " + handlerFile ) );
					LexicalPreservingPrinter.setup( handlerCU );
					var handlerClassOpt = handlerCU.getClassByName( handlerClassName );

					if (handlerClassOpt.isEmpty()) {
						// System.out.println( "기존 핸들러 클래스가 없음: " + handlerClassName );
						return false;

					}

					handlerClass = handlerClassOpt.get();

					if (! hasMethod( handlerClass, handlerMethodName )) {
						addHandlerMethod( handlerClass, handlerMethodName );

					}

				}

			} else {
				handlerCU = new CompilationUnit();
				handlerCU.setPackageDeclaration( targetHandlerPackage );
				handlerClass = handlerCU.addClass( handlerClassName ).setPublic( true );
				// addAutowiredField( handlerClass, "mongoQueryBuilder", "MongoQueryBuilder" );
				addHandlerMethod( handlerClass, handlerMethodName );

			}

			addHandlerAnnotations( handlerCU, handlerClass );
			addHandlerRequiredImports( handlerCU );
			changed |= saveFileWithFormatting( handlerFile.toPath(), handlerCU );

		} catch (Exception e) {
			e.printStackTrace();

		}

		return changed;

	}

	private Optional<File> findHandlerFile(
		String handlerClassName, String targetHandlerPackage
	) {

		Path expectedFile = handlerFileForPackage( handlerClassName, targetHandlerPackage );
		if (Files.exists( expectedFile ))
			return Optional.of( expectedFile.toFile() );

		Path handlerRoot = Paths.get( config.handlerOutputDir() );
		if (! Files.exists( handlerRoot ))
			return Optional.empty();

		try (Stream<Path> paths = Files.walk( handlerRoot )) {
			List<Path> matches = paths
				.filter( Files::isRegularFile )
				.filter( path -> path.getFileName().toString().equals( handlerClassName + ".java" ) )
				.toList();

			if (matches.size() > 1) {
				throw new IllegalStateException(
					"Multiple handler classes found for " + handlerClassName + ": " + matches
				);

			}

			return matches.stream().findFirst().map( Path::toFile );

		} catch (IOException e) {
			throw new RuntimeException( "Failed to scan handler package: " + handlerRoot, e );

		}

	}

	private Path handlerFileForPackage(
		String handlerClassName, String targetHandlerPackage
	) {

		String relativePackage = targetHandlerPackage.equals( config.handlerPackage() )
			? ""
			: targetHandlerPackage.substring( config.handlerPackage().length() + 1 ).replace( '.', File.separatorChar );
		return relativePackage.isBlank()
			? Paths.get( config.handlerOutputDir(), handlerClassName + ".java" )
			: Paths.get( config.handlerOutputDir(), relativePackage, handlerClassName + ".java" );

	}

	private String resolveTargetHandlerPackage(
		CompilationUnit routerCU
	) {

		String routerSourcePackage = routerCU.getPackageDeclaration()
			.map( declaration -> declaration.getNameAsString() )
			.orElse( config.routerPackage() );

		if (
			! routerSourcePackage.equals( config.routerPackage() )
				&& ! routerSourcePackage.startsWith( config.routerPackage() + "." )
		)
			return config.handlerPackage();

		String childPackage = routerSourcePackage.substring( config.routerPackage().length() );
		return config.handlerPackage() + childPackage;

	}

	private void addHandlerAnnotations(
		CompilationUnit cu, ClassOrInterfaceDeclaration handlerClass
	) {

		for (Class<?> annotationType : config.autoinjectionHandlerAnnotations()) {
			if (handlerClass.getAnnotationByName( annotationType.getSimpleName() ).isEmpty())
				handlerClass.addAnnotation( annotationType.getSimpleName() );
			addImportIfAbsent( cu, annotationType.getCanonicalName() );

		}

	}

	/** 메서드가 RouterFunction<ServerResponse> 반환인지 판단 */
	private boolean isRouterFunctionReturnType(
		MethodDeclaration method
	) {

		if (! method.getType().isClassOrInterfaceType())
			return false;
		ClassOrInterfaceType t = method.getType().asClassOrInterfaceType();
		if (! t.getNameAsString().equals( "RouterFunction" ))
			return false;
		if (t.getTypeArguments().isEmpty())
			return false;
		return t
			.getTypeArguments()
			.get()
			.stream()
			.filter( ta -> ta.isClassOrInterfaceType() )
			.map( ta -> ta.asClassOrInterfaceType().getNameAsString() )
			.anyMatch( name -> name.equals( "ServerResponse" ) );

	}

	private void addAutowiredField(
		ClassOrInterfaceDeclaration clazz, String fieldName, String fieldType
	) {

		FieldDeclaration field = clazz.addField( fieldType, fieldName, Modifier.Keyword.PRIVATE );
		field.addAnnotation( "Autowired" );

	}

	private void addHandlerMethod(
		ClassOrInterfaceDeclaration clazz, String methodName
	) {

		if (methodName == null)
			return;
		MethodDeclaration method = clazz.addMethod( methodName, Modifier.Keyword.PUBLIC );
		method.setType( "Mono<ServerResponse>" );
		method.addParameter( new Parameter( new ClassOrInterfaceType( null, "ServerRequest" ), "request" ) );

		BlockStmt body = new BlockStmt();
		MethodCallExpr okCall = new MethodCallExpr( null, "ok" );
		MethodCallExpr contentTypeCall = new MethodCallExpr( okCall, "contentType" );
		contentTypeCall.addArgument( new FieldAccessExpr( new NameExpr( "MediaType" ), "APPLICATION_JSON" ) );

		MethodCallExpr responseCall = new MethodCallExpr( null, "response" );
		responseCall.addArgument( new NameExpr( "Result._0" ) );

		MethodCallExpr bodyCall = new MethodCallExpr( contentTypeCall, "body" );
		bodyCall.addArgument( responseCall );
		bodyCall.addArgument( new ClassExpr( StaticJavaParser.parseClassOrInterfaceType( "ResponseWrapper" ) ) );

		body.addStatement( new ReturnStmt( bodyCall ) );
		method.setBody( body );

	}

	private boolean hasMethod(
		ClassOrInterfaceDeclaration clazz, String methodName
	) {

		return methodName != null && ! clazz.getMethodsByName( methodName ).isEmpty();

	}

	private String convertPathToMethodName(
		String path
	) {

		String[] parts = path.split( "/" );
		StringBuilder methodName = new StringBuilder();

		for (String part : parts) {
			if (part.isEmpty())
				continue;
			methodName.append( Stream.of( part.split( "-" ) ).map( this::capitalize ).collect( Collectors.joining() ) );

		}

		if (methodName.length() > 0) {
			methodName.replace( 0, 1, methodName.substring( 0, 1 ).toLowerCase() );

		}

		return methodName.toString();

	}

	private String capitalize(
		String s
	) {

		if (s == null || s.isEmpty())
			return s;
		return s.substring( 0, 1 ).toUpperCase() + s.substring( 1 );

	}

	private String capitalizeFirst(
		String s
	) {

		if (s == null || s.isEmpty())
			return s;
		return s.substring( 0, 1 ).toUpperCase() + s.substring( 1 );

	}

	/** return null 인 경우 기본 route 체인 생성 */
	private MethodCallExpr createRouteNestInvocation(
		String pathForNesting
	) {

		String firstBuilderName = "builder";
		MethodCallExpr routeCall = new MethodCallExpr( null, "route" );

		MethodCallExpr pathCall = new MethodCallExpr( null, "path" );
		pathCall.addArgument( new StringLiteralExpr( pathForNesting ) );

		LambdaExpr lambda = new LambdaExpr();
		Parameter builderParam = new Parameter( new UnknownType(), firstBuilderName );
		lambda.addParameter( builderParam );

		String[] paths = {
			"/search", "/create", "/update", "/delete"
		};
		MethodCallExpr lastNest = createNestedCalls( firstBuilderName, paths );
		lambda.setBody( new BlockStmt().addStatement( lastNest ) );

		MethodCallExpr initialNest = new MethodCallExpr( routeCall, "nest" );
		initialNest.addArgument( pathCall );
		initialNest.addArgument( lambda );

		return new MethodCallExpr( initialNest, "build" );

	}

	private MethodCallExpr createNestedCalls(
		String firstBuilderName, String[] paths
	) {

		MethodCallExpr currentNest = null;

		for (int i = 0, len = paths.length; i < len; i++) {
			String path = paths[i];
			String builderName = path.substring( 1 ) + "Builder";

			MethodCallExpr pathCall = new MethodCallExpr( null, "path" );
			pathCall.addArgument( new StringLiteralExpr( path ) );

			LambdaExpr lambda = new LambdaExpr();
			Parameter nestedBuilderParam = new Parameter( new UnknownType(), builderName );
			lambda.addParameter( nestedBuilderParam );

			String httpMethod = switch (path) {
				case "/search" -> "GET";
				case "/create" -> "POST";
				case "/update" -> "PUT";
				case "/delete" -> "DELETE";
				default -> throw new IllegalArgumentException( "Unexpected value: " + path );

			};

			MethodCallExpr getCall = new MethodCallExpr( new NameExpr( builderName ), httpMethod );
			getCall.addArgument( new StringLiteralExpr( "" ) ); // 경로
			getCall
				.addArgument(
					new MethodCallExpr( null, "accept" )
						.addArgument( new FieldAccessExpr( new NameExpr( "MediaType" ), "APPLICATION_JSON" ) )
				);
			getCall
				.addArgument(
					new LambdaExpr(
						new Parameter( new UnknownType(), "request" ),
						new BlockStmt()
							.addStatement(
								new ReturnStmt(
									StaticJavaParser
										.parseExpression(
											"org.springframework.web.reactive.function.server.ServerResponse.ok().bodyValue(\"\")"
										)
								)
							)
					)
				);

			BlockStmt lambdaBody = new BlockStmt();
			lambdaBody.addStatement( getCall );
			lambda.setBody( lambdaBody );

			MethodCallExpr newNest = new MethodCallExpr(
				(currentNest == null ? new NameExpr( i == 0 ? firstBuilderName + "\n" : builderName ) : currentNest),
				"nest"
			);
			newNest.addArgument( pathCall );
			newNest.addArgument( lambda );

			currentNest = newNest;

		}

		return currentNest;

	}

	private boolean isNullLiteral(
		Expression expr
	) {

		return expr.isNullLiteralExpr();

	}

	private boolean saveFileWithFormatting(
		Path filePath, CompilationUnit cu
	) {

		try {
			String newContent = LexicalPreservingPrinter.print( cu );
			boolean changed = writeIfChanged( filePath, newContent.getBytes( StandardCharsets.UTF_8 ) );

			if (changed) {
				System.out.println( "File saved with changes: " + filePath );

			} else {
				System.out.println( "No changes: " + filePath );

			}

			return changed;

		} catch (Exception e) {
			System.err.println( "Error saving file: " + filePath );
			e.printStackTrace();
			return false;

		}

	}

	private String groupPath( MethodCallExpr call ) {
		if (call.getArguments().size() != 2) return null;
		Expression first = call.getArgument( 0 );
		if (call.getNameAsString().equals( "path" )) return sourcePath( first, new HashSet<>() );
		if (List.of( "nest", "andNest" ).contains( call.getNameAsString() )) return sourcePath( first, new HashSet<>() );
		return null;
	}

	private String enclosingGroup( MethodCallExpr route ) {
		String group = null;
		for (Node child = route; child.getParentNode().isPresent(); child = child.getParentNode().get()) {
			if (child.getParentNode().get() instanceof MethodCallExpr parent && parent.getArguments().size() == 2 && parent.getArgument( 1 ) == child) {
				String prefix = groupPath( parent );
				if (prefix != null) group = prefix;
			}
		}
		return group;
	}

	private String sourcePath( Expression expression, Set<Expression> visiting ) {
		if (!visiting.add( expression )) return null;
		try {
			if (expression.isStringLiteralExpr()) return expression.asStringLiteralExpr().asString();
			if (expression.isEnclosedExpr()) return sourcePath( expression.asEnclosedExpr().getInner(), visiting );
			if (expression.isBinaryExpr() && expression.asBinaryExpr().getOperator() == BinaryExpr.Operator.PLUS) {
				String left = sourcePath( expression.asBinaryExpr().getLeft(), visiting );
				String right = sourcePath( expression.asBinaryExpr().getRight(), visiting );
				return left == null || right == null ? null : left + right;
			}
			if (expression.isMethodCallExpr()) {
				var call = expression.asMethodCallExpr();
				String name = call.getNameAsString();
				if ((name.equals( "path" ) || isHttpMethodCall( call )) && !call.getArguments().isEmpty())
					return sourcePath( call.getArgument( 0 ), visiting );
				if (List.of( "and", "or" ).contains( name ) && call.getArguments().size() == 1) {
					var left = call.getScope().map( scope -> sourcePath( scope, visiting ) );
					return left.orElseGet( () -> sourcePath( call.getArgument( 0 ), visiting ) );
				}
				return null;
			}
			if (!expression.isNameExpr() && !expression.isFieldAccessExpr()) return null;
			var declaration = expression.isNameExpr() ? expression.asNameExpr().resolve() : expression.asFieldAccessExpr().resolve();
			Node node = declaration.toAst().orElse( null );
			if (node == null) return null;
			var variable = node.findFirst( VariableDeclarator.class, v -> v.getNameAsString().equals( declaration.getName() ) ).orElse( null );
			if (variable == null) return null;
			if (declaration.isField()) {
				if (!(variable.getParentNode().orElse( null ) instanceof FieldDeclaration field && field.isFinal())) return null;
			} else {
				var method = variable.findAncestor( MethodDeclaration.class, owner -> owner.getBody().isPresent() );
				if (method.isEmpty() || method.get().findFirst( AssignExpr.class, assign -> assign.getTarget().isNameExpr()
					&& assign.getTarget().asNameExpr().getNameAsString().equals( declaration.getName() ) ).isPresent()) return null;
			}
			return variable.getInitializer().map( init -> sourcePath( init, visiting ) ).orElse( null );
		} catch (com.github.javaparser.resolution.UnsolvedSymbolException | UnsupportedOperationException unresolved) {
			return null;
		} finally {
			visiting.remove( expression );
		}
	}

	private RouteMapping routeMapping( MethodCallExpr call ) {
		if (call.getArguments().size() < 2) return null;
		if (!isHttpMethodCall( call ) && !List.of( "route", "andRoute" ).contains( call.getNameAsString() )) return null;
		Expression handler = call.getArguments().getLast().orElseThrow();
		if (!handler.isNullLiteralExpr() && !handler.isLambdaExpr()) return null;
		String path = sourcePath( call.getArgument( 0 ), new HashSet<>() );
		return path == null ? null : new RouteMapping( call, path, handler );
	}

	private boolean isHttpMethodCall( MethodCallExpr call ) {
		return RouteUtil.HTTP_METHODS.contains( call.getNameAsString() );
	}

	private void addHandlerRequiredImports(
		CompilationUnit cu
	) {

		for (Class<?> c : config.autoinjectionHandlerRequiredImports()) {
			addImportIfAbsent( cu, c.getCanonicalName() );

		}

		for (StaticImportSpec spec : config.autoinjectionHandlerRequiredImportsStatic()) {
			String base = spec.type().getCanonicalName();
			String name = spec.wildcard() ? (base + ".*") : (base + "." + spec.member());
			addStaticImportIfAbsent( cu, name, spec.wildcard() );

		}

	}

	// 중복 방지용 헬퍼
	private void addImportIfAbsent(
		CompilationUnit cu, String fqn
	) {

		boolean exists = cu.getImports().stream().anyMatch( im -> ! im.isStatic() && im.getNameAsString().equals( fqn ) );
		if (! exists)
			cu.addImport( fqn );

	}

	private void addStaticImportIfAbsent(
		CompilationUnit cu, String fqnWithMemberOrStar, boolean isStar
	) {

		boolean exists = cu.getImports().stream().anyMatch( im -> im.isStatic() && im.getNameAsString().equals( fqnWithMemberOrStar ) );

		if (! exists) {
			cu.addImport( new ImportDeclaration( new Name( fqnWithMemberOrStar ), true, isStar ) );

		}

	}

	/** 경로 매핑 정보 */
	private static class RouteMapping {

		private final MethodCallExpr httpMethod;

		private final String path;

		private final String handler;

		private final Expression handlerExpression;

		public RouteMapping(
							MethodCallExpr httpMethod,
							String path,
							Expression handlerExpression
		) {

			this.httpMethod = httpMethod;
			this.path = path;
			this.handler = handlerExpression.toString();
			this.handlerExpression = handlerExpression;

		}

		public boolean isHandlerNull() {

			if (this.handler == null)
				return true;

			String value = this.handler.trim();
			return value.equals( "null" ) || value.equals( "//" );

		}

		public boolean isLambdaNullReturn() {

			if (!handlerExpression.isLambdaExpr()) return false;
			var lambda = handlerExpression.asLambdaExpr();
			if (lambda.getExpressionBody().isPresent()) return lambda.getExpressionBody().get().isNullLiteralExpr();
			if (!lambda.getBody().isBlockStmt()) return false;
			var statements = lambda.getBody().asBlockStmt().getStatements();
			return statements.size() == 1
				&& statements.get(0).isReturnStmt()
				&& statements.get(0).asReturnStmt().getExpression().filter(Expression::isNullLiteralExpr).isPresent();

		}

		@Override
		public String toString() {

			return String.format( "HTTP Method: %s, Path: %s, Handler: %s", httpMethod.getNameAsString(), path, handler );

		}

	}

	// @SuppressWarnings("resource")
	// public static void main(
	// String[] args
	// )
	// throws IOException {
	//
	// new HandlerGenerator(
	// HandlerGenerator.Config
	// .builder()
	// .rootPath( "src/main/java" )
	// .routerPackage( "com.byeolnaerim.web.route" )
	// .scanWholeProject( false )
	// .handlerPackage( "com.byeolnaerim.web.handler" )
	// .handlerOutputDir( "src/main/java/com/npl/auction/platform/web/handler/" )
	//
	// // 일반 import 주입 (Class 기반)
	// .addAutoImport( com.byeolnaerim.util.MongoQueryBuilder.class )
	// .addAutoImport( com.byeolnaerim.util.ResponseWrapper.class )
	// .addAutoImport( com.byeolnaerim.util.exception.DefineGlobalErrorException.Result.class )
	//
	// // static import 주입
	// .addStaticAutoImport( HandlerGenerator.StaticImportSpec.of(
	// com.byeolnaerim.util.ResponseWrapper.class, "response" ) )
	// .addStaticAutoImport( HandlerGenerator.StaticImportSpec.of(
	// com.byeolnaerim.util.FieldsPair.class, "pair" ) )
	// .addStaticAutoImport( HandlerGenerator.StaticImportSpec.of(
	// org.springframework.web.reactive.function.server.ServerResponse.class, "ok" ) )
	// .build()
	// ).generateFiles();
	//
	// }

}
