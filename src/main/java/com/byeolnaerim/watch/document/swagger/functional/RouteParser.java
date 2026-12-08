package com.byeolnaerim.watch.document.swagger.functional;


import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import com.byeolnaerim.watch.RouteUtil;
import spoon.Launcher;
import spoon.reflect.CtModel;
import spoon.reflect.code.CtExpression;
import spoon.reflect.code.CtFieldAccess;
import spoon.reflect.code.CtInvocation;
import spoon.reflect.code.CtLiteral;
import spoon.reflect.code.CtBinaryOperator;
import spoon.reflect.code.BinaryOperatorKind;
import spoon.reflect.code.CtLocalVariable;
import spoon.reflect.code.CtVariableRead;
import spoon.reflect.code.CtVariableWrite;
import spoon.reflect.declaration.CtVariable;
import java.util.HashSet;
import org.springframework.http.MediaType;
import spoon.reflect.declaration.CtElement;
import spoon.reflect.declaration.CtMethod;
import spoon.reflect.visitor.filter.TypeFilter;


/** Reads the predicate and handler from the same WebFlux route registration. */
public class RouteParser {

	public static final Set<String> HTTP_METHODS = RouteUtil.HTTP_METHODS;

	private static boolean isRegistration( CtInvocation<?> call ) {
		var owner = call.getExecutable().getDeclaringType();
		String name = call.getExecutable().getSimpleName();
		if (owner == null || call.getArguments().isEmpty()) return false;
		String type = owner.getQualifiedName();
		return switch (type) {
			case "org.springframework.web.reactive.function.server.RouterFunctions$Builder" ->
				HTTP_METHODS.contains( name ) || name.equals( "route" );
			case "org.springframework.web.reactive.function.server.RouterFunctions" -> name.equals( "route" );
			case "org.springframework.web.reactive.function.server.RouterFunction" -> name.equals( "andRoute" );
			default -> false;
		};
	}

	public static List<RouteInfo> extractRoutes( CtMethod<?> router ) {
		List<RouteInfo> routes = new ArrayList<>();
		for (CtInvocation<?> call : router.getElements( new TypeFilter<>( CtInvocation.class ) )) {
			if (isRegistration( call )) routes.addAll( routesFor( call, router.getSimpleName() ) );
		}
		return routes;
	}

	/** Also accepts the inner HTTP predicate for callers of the original single-route API. */
	public static RouteInfo extractRouteInfoFromHttpCall( CtInvocation<?> httpCall, String routeMethodName ) {
		CtElement current = httpCall;
		while (current instanceof CtInvocation<?> call) {
			if (isRegistration( call )) {
				List<RouteInfo> routes = routesFor( call, routeMethodName );
				return routes.isEmpty() ? null : routes.get( 0 );
			}
			current = call.getParent();
		}
		return null;
	}

	// Follow constant fields and effectively final locals without executing application code.
	private static CtExpression<?> initializer( CtVariableRead<?> read ) {
		CtVariable<?> variable = read.getVariable().getDeclaration();
		if (variable == null) return null;
		if (!variable.isFinal()) {
			if (!(variable instanceof CtLocalVariable<?> local)) return null;
			var writes = local.getParent().getElements( new TypeFilter<>( CtVariableWrite.class ) );
			if (writes.stream().anyMatch( write -> write.getVariable().getDeclaration() == local )) return null;
		}
		return variable.getDefaultExpression();
	}

	private static CtExpression<?> resolve( CtExpression<?> expression ) {
		Set<CtExpression<?>> seen = new HashSet<>();
		while (expression instanceof CtVariableRead<?> read && seen.add( expression )) {
			var value = initializer( read );
			if (value == null) break;
			expression = value;
		}
		return expression;
	}

	private static String stringValue( CtExpression<?> expression ) {
		return stringValue( expression, new HashSet<>() );
	}

	private static String stringValue( CtExpression<?> expression, Set<CtExpression<?>> resolving ) {
		expression = resolve( expression );
		if (expression instanceof CtLiteral<?> literal && literal.getValue() instanceof String text) return text;
		if (expression instanceof CtBinaryOperator<?> op && op.getKind() == BinaryOperatorKind.PLUS && resolving.add( op )) {
			String left = stringValue( op.getLeftHandOperand(), resolving );
			String right = stringValue( op.getRightHandOperand(), resolving );
			resolving.remove( op );
			return left == null || right == null ? null : left + right;
		}
		return null;
	}

	static String mediaType( CtExpression<?> expression ) {
		if (expression instanceof CtFieldAccess<?> field && field.getVariable().getDeclaringType() != null
			&& MediaType.class.getName().equals( field.getVariable().getDeclaringType().getQualifiedName() )) {
			try {
				return MediaType.class.getField( field.getVariable().getSimpleName() ).get( null ).toString();
			} catch (ReflectiveOperationException ignored) { return null; }
		}
		var value = resolve( expression );
		if (value != expression && value instanceof CtFieldAccess<?>) return mediaType( value );
		if (value instanceof CtInvocation<?> call && call.getArguments().size() == 1
			&& List.of( "valueOf", "parseMediaType" ).contains( call.getExecutable().getSimpleName() ))
			return stringValue( call.getArguments().getFirst() );
		return null;
	}

	private static List<RouteInfo> routesFor( CtInvocation<?> call, String group ) {
		var args = call.getArguments();
		String verb = call.getExecutable().getSimpleName();
		String method = HTTP_METHODS.contains( verb ) ? verb : "";
		String path = "";
		List<List<CtInvocation<?>>> alternatives = List.of( List.of() );
		for (var argument : args.subList( 0, args.size() - 1 )) {
			String literal = stringValue( argument );
			if (literal != null) path = literal;
			else if (argument.getType() != null && "java.lang.String".equals( argument.getType().getQualifiedName() )) return List.of();
			else if (resolve( argument ) instanceof CtInvocation<?> predicate) alternatives = predicateBranches( predicate );
		}

		List<RouteInfo> routes = new ArrayList<>();
		List<String> prefixes = nestedPaths( call );
		for (var predicates : alternatives) {
			String httpMethod = method;
			String segment = path;
			List<String> media = new ArrayList<>();
			for (var predicate : predicates) {
				String name = predicate.getExecutable().getSimpleName();
				var params = predicate.getArguments();
				String predicateMethod = HTTP_METHODS.contains( name ) ? name : "";
				if (name.equals( "method" ) && params.size() == 1 && params.get( 0 ) instanceof CtFieldAccess<?> field)
					predicateMethod = field.getVariable().getSimpleName();
				if (!predicateMethod.isEmpty()) {
					if (!httpMethod.isEmpty() && !httpMethod.equals( predicateMethod )) {
						segment = null;
						break;
					}
					httpMethod = predicateMethod;
				}
				if ((HTTP_METHODS.contains( name ) || name.equals( "path" )) && !params.isEmpty()) {
					segment = stringValue( params.getFirst() );
					if (segment == null) break;
				}
				if (name.equals( "accept" )) params.stream().map( RouteParser::mediaType ).filter( java.util.Objects::nonNull ).forEach( media::add );
			}
			if (!HTTP_METHODS.contains( httpMethod ) || segment == null) continue;
			for (String prefix : prefixes) {
				String fullPath = joinPath( prefix, segment );
				if (fullPath.isEmpty()) fullPath = "/";
				RouteInfo info = new RouteInfo();
				info.setHttpMethod( httpMethod );
				info.setUrl( fullPath );
				info.setEndpoint( Arrays.stream( fullPath.split( "/" ) ).reduce( (first, last) -> last ).orElse( "" ) );
				String parentGroup = RouteUtil.convertMethodNameToPath( group );
				info.setParentGroup( parentGroup );
				String subPath = Arrays.stream( fullPath.replace( parentGroup, "" ).split( "/" ) )
					.filter( part -> !part.isBlank() ).findFirst().orElse( "" );
				info.setChildGroup( List.of( "search", "create", "delete", "update" ).contains( subPath ) ? subPath : "" );
				info.getAcceptMediaTypes().addAll( media );
				info.setHandlerInfoCtExpression( args.getLast() );
				routes.add( info );
			}
		}
		return routes;
	}

	private static List<List<CtInvocation<?>>> predicateBranches( CtInvocation<?> predicate ) {
		String name = predicate.getExecutable().getSimpleName();
		if (!(name.equals( "and" ) || name.equals( "or" ))) return List.of( List.of( predicate ) );
		if (predicate.getArguments().size() != 1) return List.of();
		List<List<CtInvocation<?>>> neutral = name.equals( "and" ) ? List.of( List.of() ) : List.of();
		var leftBranches = resolve( predicate.getTarget() ) instanceof CtInvocation<?> left ? predicateBranches( left ) : neutral;
		var rightBranches = resolve( predicate.getArguments().getFirst() ) instanceof CtInvocation<?> right ? predicateBranches( right ) : neutral;
		List<List<CtInvocation<?>>> result = new ArrayList<>();
		if (name.equals( "or" )) {
			result.addAll( leftBranches );
			result.addAll( rightBranches );
		} else {
			for (var a : leftBranches) for (var b : rightBranches) {
				List<CtInvocation<?>> branch = new ArrayList<>( a );
				branch.addAll( b );
				result.add( branch );
			}
		}
		return result;
	}

	private static String joinPath( String prefix, String path ) {
		if (path.isEmpty()) return prefix;
		if (!path.startsWith( "/" )) path = "/" + path;
		return (prefix.endsWith( "/" ) ? prefix.substring( 0, prefix.length() - 1 ) : prefix) + path;
	}

	private static List<String> nestedPaths( CtInvocation<?> registration ) {
		List<String> paths = List.of( "" );
		for (CtElement child = registration; child.isParentInitialized(); child = child.getParent()) {
			if (!(child.getParent() instanceof CtInvocation<?> parent)) continue;
			var args = parent.getArguments();
			if (args.size() != 2 || args.get( 1 ) != child) continue;
			String name = parent.getExecutable().getSimpleName();
			CtExpression<?> prefix = args.getFirst();
			List<String> prefixes = new ArrayList<>();
			if (name.equals( "path" )) {
				String value = stringValue( prefix );
				if (value != null) prefixes.add( value );
			} else if (name.equals( "nest" ) || name.equals( "andNest" )) {
				if (resolve( prefix ) instanceof CtInvocation<?> predicate) {
					for (var branch : predicateBranches( predicate )) {
						var pathPredicate = branch.stream().filter( part -> part.getExecutable().getSimpleName().equals( "path" )
							|| HTTP_METHODS.contains( part.getExecutable().getSimpleName() ) ).findFirst();
						if (pathPredicate.isEmpty() || pathPredicate.get().getArguments().isEmpty()) prefixes.add( "" );
						else {
							String value = stringValue( pathPredicate.get().getArguments().getFirst() );
							if (value != null) prefixes.add( value );
						}
					}
				}
			} else continue;
			List<String> combined = new ArrayList<>();
			for (String outer : prefixes) for (String inner : paths) combined.add( joinPath( "", joinPath( outer, inner ) ) );
			paths = combined;
		}
		return paths;
	}

	public static void main(
		String[] args
	)
		throws Exception {

		// MainRouter.java 의 실제 경로를 지정
		File sourceDir = new File( "src/main/java" );

		Launcher launcher = new Launcher();
		launcher.addInputResource( sourceDir.getPath() );
		launcher.getEnvironment().setAutoImports( true );
		launcher.getEnvironment().setNoClasspath( true );
		launcher.buildModel();

		CtModel model = launcher.getModel();

		// @Bean + RouterFunction<ServerResponse> 메서드 찾기
		List<CtMethod<?>> routerMethods = model
			.getElements(
				(CtMethod<?> m) -> m.getAnnotations().stream().anyMatch( a -> a.getAnnotationType().getSimpleName().equals( "Bean" ) ) && m.getType().getSimpleName().contains( "RouterFunction" )
			);

		for (CtMethod<?> routerMethod : routerMethods) {
			String routeMethodName = routerMethod.getSimpleName();
			System.out.println( "=== Parsing routes in method: " + routeMethodName + " ===" );

			// 해당 메서드 내 GET/POST/PUT/DELETE 호출 모두 찾기
			for (RouteInfo info : extractRoutes( routerMethod )) {

				if (info != null) {
					System.out.println( info );

				}

			}

		}

	}

}
