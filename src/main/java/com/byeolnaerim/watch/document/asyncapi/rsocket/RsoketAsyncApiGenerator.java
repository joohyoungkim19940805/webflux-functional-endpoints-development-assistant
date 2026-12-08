package com.byeolnaerim.watch.document.asyncapi.rsocket;


import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.net.URI;
import java.util.stream.Collectors;
import com.byeolnaerim.watch.RouteUtil;
import tools.jackson.databind.json.JsonMapper;


/**
 * Generates an AsyncAPI 3.1.0 JSON document from parsed RSocket route metadata.
 * <p>This generator groups routes by destination, builds receive operations and their replies,
 * emits reusable message and schema components, and attaches RSocket-specific metadata
 * through {@code x-rsocket} extension fields.</p>
 * RsoketRouteInfo 목록을 AsyncAPI(3.1.0) 문서(JSON)로 변환.
 * - AsyncAPI Studio로 UI 렌더링 가능
 * - nodejs/typescript에서 파싱하여 서비스/유니언 타입 코드를 만들기 쉽도록
 * RSocket 전용 메타를 x-rsocket 확장 필드에 포함
 * NOTE:
 * - Rsoket 모듈이 REST(swagger) 모듈에 의존하지 않도록 HandlerInfo를 사용하지 않는다.
 */
public class RsoketAsyncApiGenerator {

	private static final JsonMapper OBJECT_MAPPER = JsonMapper.builder().findAndAddModules().build();

	/**
	 * Mutable options used when generating the AsyncAPI document.
	 */
	public static final class Options {

		private String title = "RSocket API";

		private String version = "1.0.0";

		private String description = "Generated from Spring RSocket @Controller/@MessageMapping";

		private String serverName = "rsocket";

		private String serverUrl = "tcp://localhost:7000";

		private String defaultContentType = "application/json";

		/**
		 * Returns the AsyncAPI document title.
		 *
		 * @return the document title
		 */
		public String getTitle() { return title; }

		/**
		 * Sets the AsyncAPI document title.
		 *
		 * @param title
		 *            the document title
		 * 
		 * @return this options object
		 */
		public Options setTitle(
			String title
		) {

			this.title = title;
			return this;

		}

		/**
		 * Returns the AsyncAPI document version.
		 *
		 * @return the document version
		 */
		public String getVersion() { return version; }

		/**
		 * Sets the AsyncAPI document version.
		 *
		 * @param version
		 *            the document version
		 * 
		 * @return this options object
		 */
		public Options setVersion(
			String version
		) {

			this.version = version;
			return this;

		}

		/**
		 * Returns the AsyncAPI document description.
		 *
		 * @return the document description
		 */
		public String getDescription() { return description; }

		/**
		 * Sets the AsyncAPI document description.
		 *
		 * @param description
		 *            the document description
		 * 
		 * @return this options object
		 */
		public Options setDescription(
			String description
		) {

			this.description = description;
			return this;

		}

		/**
		 * Returns the logical server name used in the AsyncAPI document.
		 *
		 * @return the server name
		 */
		public String getServerName() { return serverName; }

		/**
		 * Sets the logical server name used in the AsyncAPI document.
		 *
		 * @param serverName
		 *            the server name
		 * 
		 * @return this options object
		 */
		public Options setServerName(
			String serverName
		) {

			this.serverName = serverName;
			return this;

		}

		/**
		 * Returns the RSocket server URL.
		 *
		 * @return the server URL
		 */
		public String getServerUrl() { return serverUrl; }

		/**
		 * Sets the RSocket server URL.
		 *
		 * @param serverUrl
		 *            the server URL
		 * 
		 * @return this options object
		 */
		public Options setServerUrl(
			String serverUrl
		) {

			this.serverUrl = serverUrl;
			return this;

		}

		/**
		 * Returns the default content type used for generated messages.
		 *
		 * @return the default content type
		 */
		public String getDefaultContentType() { return defaultContentType; }

		/**
		 * Returns the default content type used for generated messages.
		 *
		 * @return the default content type
		 */
		public Options setDefaultContentType(
			String defaultContentType
		) {

			this.defaultContentType = defaultContentType;
			return this;

		}

	}

	/**
	 * Generates an AsyncAPI 3.1.0 JSON document from the given RSocket routes.
	 * <p>The generated document contains servers, channels, reusable schemas, reusable messages,
	 * and RSocket-specific extension metadata.</p>
	 *
	 * @param routes
	 *            the parsed RSocket routes
	 * @param options
	 *            the generation options; when {@code null}, default options are used
	 * 
	 * @return the generated AsyncAPI JSON string
	 * 
	 * @throws Exception
	 *             if JSON generation fails
	 */
	public static String generateAsyncApiJson(
		List<RsoketRouteInfo> routes, Options options
	)
		throws Exception {

		if (options == null)
			options = new Options();

		Map<String, Object> doc = new LinkedHashMap<>();
		doc.put( "asyncapi", "3.1.0" );
		Map<String, Object> info = new LinkedHashMap<>();
		info.put( "title", options.getTitle() );
		info.put( "version", options.getVersion() );
		info.put( "description", options.getDescription() );
		doc.put( "info", info );
		doc.put( "defaultContentType", options.getDefaultContentType() );

		Map<String, Object> servers = new LinkedHashMap<>();
		Map<String, Object> server = new LinkedHashMap<>();
		URI endpoint = URI.create( options.getServerUrl() );
		if (endpoint.getRawAuthority() == null) throw new IllegalArgumentException( "Expected an absolute RSocket server URL: " + endpoint );
		server.put( "host", endpoint.getRawAuthority() );
		if (!endpoint.getRawPath().isEmpty()) server.put( "pathname", endpoint.getRawPath() );
		server.put( "protocol", "rsocket" );
		servers.put( options.getServerName(), server );
		doc.put( "servers", servers );

		Map<String, Object> components = new LinkedHashMap<>();
		Map<String, Object> schemas = new LinkedHashMap<>();
		Map<String, Object> messages = new LinkedHashMap<>();
		components.put( "schemas", schemas );
		components.put( "messages", messages );
		doc.put( "components", components );

		Map<String, Object> channels = new LinkedHashMap<>();
		doc.put( "channels", channels );
		Map<String, Object> operations = new LinkedHashMap<>();
		doc.put( "operations", operations );

		Map<String, List<RsoketRouteInfo>> byDestination = routes
			.stream()
			.collect( Collectors.groupingBy( RsoketRouteInfo::getDestination, LinkedHashMap::new, Collectors.toList() ) );

		for (Map.Entry<String, List<RsoketRouteInfo>> e : byDestination.entrySet()) {
			String destination = e.getKey();
			List<RsoketRouteInfo> destRoutes = e.getValue();

			Map<String, Object> ch = new LinkedHashMap<>();
			ch.put( "address", destination );
			ch.put( "description", "RSocket destination: " + destination );

			Map<String, Object> params = buildChannelParameters( destRoutes, schemas );
			if (! params.isEmpty())
				ch.put( "parameters", params );

			String channelId = uniqueId( toOperationId( destination ), channels );
			String channelRef = "#/channels/" + channelId;
			Map<String, Object> channelMessages = new LinkedHashMap<>();
			List<Map<String, String>> requests = new ArrayList<>();
			List<Map<String, String>> replies = new ArrayList<>();
			for (RsoketRouteInfo route : destRoutes) {
				String request = ensureRequestMessage( route, messages, schemas );
				channelMessages.put( request, Map.of( "$ref", "#/components/messages/" + request ) );
				requests.add( Map.of( "$ref", channelRef + "/messages/" + request ) );
				var handler = route.getHandlerInfo();
				if (handler == null || handler.getResponseBodyInfo().isEmpty() ||
						isVoid( handler.getResponseBodyInfo().values().iterator().next() )) continue;
				String reply = ensureResponseMessage( route, messages, schemas );
				channelMessages.put( reply, Map.of( "$ref", "#/components/messages/" + reply ) );
				replies.add( Map.of( "$ref", channelRef + "/messages/" + reply ) );
			}
			ch.put( "messages", channelMessages );
			ch.put( "x-rsocket", Map.of( "destination", destination, "routes", destRoutes.stream().map( RsoketAsyncApiGenerator::routeMeta ).toList() ) );
			channels.put( channelId, ch );

			Map<String, Object> operation = new LinkedHashMap<>();
			operation.put( "action", "receive" );
			operation.put( "channel", Map.of( "$ref", channelRef ) );
			operation.put( "messages", requests );
			if (!replies.isEmpty()) operation.put( "reply", Map.of( "channel", Map.of( "$ref", channelRef ), "messages", replies ) );
			operations.put( channelId, operation );
		}

		doc.put( "x-format", "rsocket-asyncapi" );

		return OBJECT_MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString( doc );

	}

	private static boolean isVoid(
		RsoketTypeInfo info
	) {

		if (info == null)
			return true;
		Class<?> t = info.getType();
		if (t == Void.class || t == void.class)
			return true;
		String q = (info.getTypeRef() != null) ? info.getTypeRef().getQualifiedName() : null;
		return "java.lang.Void".equals( q ) || "void".equals( q );

	}

	// ---------------------------
	// Channel parameters
	// ---------------------------

	private static Map<String, Object> buildChannelParameters(
		List<RsoketRouteInfo> destRoutes, Map<String, Object> schemas
	) {

		Map<String, Object> params = new LinkedHashMap<>();

		for (RsoketRouteInfo r : destRoutes) {
			RsoketHandlerInfo hi = r.getHandlerInfo();
			if (hi == null)
				continue;

			hi.getDestinationVariableInfo().forEach( (name, info) -> {
				if (params.containsKey( name )) { return; }

				Map<String, Object> param = new LinkedHashMap<>();
				param.put( "description", "Destination variable: " + name );
				param.put( "x-schema", mapType( info, schemas ) );
				params.put( name, param );

			} );

		}

		return params;

	}

	// ---------------------------
	// Messages
	// ---------------------------

	@SuppressWarnings("unchecked")
	private static String ensureRequestMessage(
		RsoketRouteInfo route, Map<String, Object> messages, Map<String, Object> schemas
	) {

		String msgKey = uniqueId( safeId( route.getControllerSimpleName() + "_" + route.getMethod() + "_Request" ), messages );

		Map<String, Object> msg = new LinkedHashMap<>();
		msg.put( "name", msgKey );
		msg.put( "title", route.getControllerSimpleName() + "." + route.getMethod() + " request" );

		RsoketHandlerInfo hi = route.getHandlerInfo();
		Object payloadSchema = buildRequestPayloadSchema( hi, schemas );
		msg.put( "payload", payloadSchema );

		msg.put( "x-rsocket", messageMeta( route, "request" ) );
		messages.put( msgKey, msg );
		return msgKey;

	}

	private static String ensureResponseMessage(
		RsoketRouteInfo route, Map<String, Object> messages, Map<String, Object> schemas
	) {

		String msgKey = uniqueId( safeId( route.getControllerSimpleName() + "_" + route.getMethod() + "_Response" ), messages );

		Map<String, Object> msg = new LinkedHashMap<>();
		msg.put( "name", msgKey );
		msg.put( "title", route.getControllerSimpleName() + "." + route.getMethod() + " response" );

		RsoketHandlerInfo hi = route.getHandlerInfo();
		Object payloadSchema = Map.of( "type", "object" );

		if (hi != null && ! hi.getResponseBodyInfo().isEmpty()) {
			RsoketTypeInfo resp = hi.getResponseBodyInfo().values().iterator().next();
			payloadSchema = mapType( resp, schemas );

		}

		msg.put( "payload", payloadSchema );
		msg.put( "x-rsocket", messageMeta( route, "response" ) );

		messages.put( msgKey, msg );
		return msgKey;

	}

	private static Object buildRequestPayloadSchema(
		RsoketHandlerInfo hi, Map<String, Object> schemas
	) {

		if (hi == null || hi.getPayloadInfo().isEmpty()) {
			Map<String, Object> schema = new LinkedHashMap<>();
			schema.put( "type", "object" );
			schema.put( "additionalProperties", false );
			return schema;

		}

		// 단일 payload면 그대로 사용
		if (hi.getPayloadInfo().size() == 1) {
			RsoketTypeInfo p = hi.getPayloadInfo().values().iterator().next();
			Map<String, Object> schema = mapType( p, schemas );

			// 코드 제너레이터가 원본 파라미터 이름을 알 수 있게 확장
			return new LinkedHashMap<>(
				Map
					.of(
						"allOf",
						List.of( schema, Map.of( "x-paramName", p.getName() ) )
					)
			);

		}

		// 여러 개면 object wrapper
		Map<String, Object> obj = new LinkedHashMap<>();
		obj.put( "type", "object" );
		obj.put( "additionalProperties", false );

		Map<String, Object> props = new LinkedHashMap<>();
		hi.getPayloadInfo().forEach( (name, info) -> props.put( name, mapType( info, schemas ) ) );
		obj.put( "properties", props );

		obj.put( "x-multiParam", true );
		return obj;

	}

	private static Map<String, Object> messageMeta(
		RsoketRouteInfo r, String direction
	) {

		boolean fireAndForget = false;
		RsoketHandlerInfo hi = r.getHandlerInfo();

		if (hi != null && ! hi.getResponseBodyInfo().isEmpty()) {
			RsoketTypeInfo resp = hi.getResponseBodyInfo().values().iterator().next();
			fireAndForget = !hi.hasStreamingInput() && isVoid( resp );

		}

		Map<String, Object> m = new LinkedHashMap<>();
		m.put( "direction", direction );
		m.put( "controller", r.getController() );
		m.put( "method", r.getMethod() );
		m.put( "destination", r.getDestination() );
		m.put( "publisher", r.getPublisher() );
		m.put( "interaction", interaction( r ) );
		m.put( "fireAndForget", fireAndForget );
		return m;

	}

	private static String interaction( RsoketRouteInfo route ) {
		if (route.getHandlerInfo() != null && route.getHandlerInfo().hasStreamingInput()) return "requestChannel";
		return "Flux".equals( route.getPublisher() ) ? "requestStream" : "requestResponse";
	}

	private static Map<String, Object> routeMeta(
		RsoketRouteInfo r
	) {

		Map<String, Object> m = new LinkedHashMap<>();
		m.put( "controller", r.getController() );
		m.put( "method", r.getMethod() );
		m.put( "publisher", r.getPublisher() );
		m.put( "interaction", interaction( r ) );
		return m;

	}

	// ---------------------------
	// Id helpers
	// ---------------------------

	private static String uniqueId( String base, Map<String, ?> entries ) {
		String id = base;
		for (int suffix = 2; entries.containsKey( id ); suffix++) id = base + "_" + suffix;
		return id;
	}

	private static String toOperationId(
		String destination
	) {

		String id = safeId( destination );
		if (id.isEmpty())
			id = "operation";
		if (Character.isDigit( id.charAt( 0 ) ))
			id = "_" + id;
		return id;

	}

	private static String safeId(
		String raw
	) {

		if (raw == null)
			return "";
		return raw.replaceAll( "[^A-Za-z0-9_]", "_" );

	}

	// ---------------------------
	// Schema mapping
	// ---------------------------

	private static Map<String, Object> buildSchema(
		RsoketTypeInfo info, Map<String, Object> schemas
	) {

		Map<String, Object> schema = new LinkedHashMap<>();
		Map<String, Object> properties = new LinkedHashMap<>();

		schema.put( "type", "object" );
		schema.put( "properties", properties );
		schema.put( "additionalProperties", false );

		// 타입 메타 (코드 제너레이터용)
		String javaType = javaTypeName( info );
		if (javaType != null)
			schema.put( "x-javaType", javaType );

		info.getFields().forEach( (fieldName, fieldInfo) -> {
			Map<String, Object> fieldTypeMap = mapType( fieldInfo, schemas );
			Map<String, Object> property = new LinkedHashMap<>( fieldTypeMap );

			if (fieldInfo.getDescription() != null)
				property.put( "description", fieldInfo.getDescription() );
			if (fieldInfo.getExample() != null)
				property.put( "example", fieldInfo.getExample() );

			properties.put( fieldName, property );

		} );

		return schema;

	}

	private static void ensureSchema(
		String schemaId, RsoketTypeInfo info, Map<String, Object> schemas
	) {

		if (schemas.containsKey( schemaId )) { return; }

		Map<String, Object> schema = new LinkedHashMap<>();
		schemas.put( schemaId, schema );
		schema.putAll( buildSchema( info, schemas ) );

	}

	private static String javaTypeName(
		RsoketTypeInfo info
	) {

		if (info == null)
			return null;
		if (info.getTypeRef() != null && info.getTypeRef().getQualifiedName() != null)
			return info.getTypeRef().getQualifiedName();
		if (info.getType() != null && info.getType() != Object.class)
			return info.getType().getName();
		return null;

	}

	private static String schemaId(
		RsoketTypeInfo info
	) {

		String t = javaTypeName( info );

		if (t == null) {
			// fallback: simple name
			if (info != null && info.getTypeRef() != null)
				t = info.getTypeRef().getSimpleName();
			else if (info != null && info.getType() != null)
				t = info.getType().getSimpleName();

		}

		return safeId( t == null ? "Object" : t );

	}

	@SuppressWarnings("unchecked")
	private static Map<String, Object> mapType(
		RsoketTypeInfo info, Map<String, Object> schemas
	) {

		Map<String, Object> schema = new LinkedHashMap<>();
		String q = (info != null && info.getTypeRef() != null) ? info.getTypeRef().getQualifiedName() : null;
		Class<?> type = (info != null) ? info.getType() : null;

		String typeStr = null;
		String format = null;
		List<String> enumList = new ArrayList<>();

		if (type == String.class || "java.lang.String".equals( q ))
			typeStr = "string";

		if (type == Integer.class || type == int.class || type == Long.class || type == long.class || type == Byte.class || type == byte.class || type == Short.class || type == short.class || "java.lang.Integer"
			.equals( q ) || "int".equals( q ) || "java.lang.Long".equals( q ) || "long".equals( q ) || "java.lang.Short".equals( q ) || "short".equals( q ) || "java.lang.Byte".equals( q ) || "byte"
				.equals( q )) {
			typeStr = "integer";

		}

		if (type == Double.class || type == double.class || type == Float.class || type == float.class || "java.lang.Double".equals( q ) || "double".equals( q ) || "java.lang.Float"
			.equals( q ) || "float".equals( q )) {
			typeStr = "number";

		}

		if (type == Boolean.class || type == boolean.class || "java.lang.Boolean".equals( q ) || "boolean".equals( q )) {
			typeStr = "boolean";

		}

		boolean isList = (type != null && java.util.List.class.isAssignableFrom( type )) || ("java.util.List"
			.equals( q )) || (info != null && info.getTypeRef() != null && "List".equals( info.getTypeRef().getSimpleName() ));

		if (isList) {
			schema.put( "type", "array" );
			schema.put( "items", info.getGenericTypes().isEmpty() ? Map.of() : mapType( info.getGenericTypes().getFirst(), schemas ) );
			return schema;
		}
		// date/time
		if (type == java.time.LocalDateTime.class || type == java.time.LocalDate.class || type == java.time.LocalTime.class || type == java.util.Date.class || type == java.time.Instant.class || "java.time.LocalDateTime"
			.equals( q ) || "java.time.LocalDate".equals( q ) || "java.time.LocalTime".equals( q ) || "java.util.Date".equals( q ) || "java.time.Instant".equals( q )) {
			typeStr = "string";
			format = ("java.time.LocalDate".equals( q ) || type == java.time.LocalDate.class) ? "date"
				: ("java.time.LocalTime".equals( q ) || type == java.time.LocalTime.class) ? "time"
				: "date-time";

		}

		// enum
		if (type != null && type != Object.class && type.isEnum()) {
			typeStr = "string";
			enumList.addAll( RouteUtil.parserEnumValues( type ) );

		}

		// pojo ref
		boolean isPojo = (type != null && type != Object.class && RouteUtil
			.isPojo(
				type
			)) || (info != null && info.getTypeRef() != null && info.getTypeRef().getQualifiedName() != null && ! info.getTypeRef().getQualifiedName().startsWith( "java." ) && ! info
				.getTypeRef()
				.getQualifiedName()
				.startsWith( "javax." ) && info.getTypeRef().getTypeDeclaration() != null);

		if (isPojo) {
			String id = schemaId( info );
			String ref = "#/components/schemas/" + id;
			ensureSchema( id, info, schemas );

			schema.put( "$ref", ref );
			return schema;

		}

		// special
		if ((type != null && type.getSimpleName().equals( "ObjectId" )) || "org.bson.types.ObjectId".equals( q )) {
			typeStr = "string";

		}

		if (typeStr == null)
			typeStr = "object";

		if (format != null)
			schema.put( "format", format );
		if (! enumList.isEmpty())
			schema.put( "enum", enumList );

		schema.put( "type", typeStr );
		return schema;

	}

}
