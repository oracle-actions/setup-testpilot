/*
 ** Oracle Test Pilot
 **
 ** Copyright (c) 2025-2026 Oracle
 ** Licensed under the Universal Permissive License v 1.0 as shown at https://oss.oracle.com/licenses/upl/
 */
package com.oracle.testpilot;

import com.oracle.testpilot.exception.TestPilotException;
import com.oracle.testpilot.json.JSON;
import com.oracle.testpilot.json.JSONArray;
import com.oracle.testpilot.model.*;

import java.io.*;
import java.net.ProxySelector;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Base64;

import static com.oracle.testpilot.exception.TestPilotException.*;
import static com.oracle.testpilot.model.Action.*;

/**
 * Oracle Test Pilot session.
 *
 * @author LLEFEVRE
 * @since 1.0.0
 */
public class Session {

	private static final int ONE_MINUTE_TIMEOUT = 60; // seconds
	private static final int TEN_MINUTES_TIMEOUT = 600; // seconds
	private static final int MAX_USERS = 10;
	private static final int MAX_USER_LENGTH = 118;
	private static final int COMMA_LENGTH = 1;
	private static final int MAX_USERS_LENGTH = (MAX_USER_LENGTH + COMMA_LENGTH) * MAX_USERS - COMMA_LENGTH;

	public Action action;

	private final String githubOutput;

	private final String runID;
	private final String jobID;
	private final String apiHOST;
	private String token;
	private final String clientId;

	private String users;
	private String technologyType;

	private ConnectionStringFormat connectionStringFormat;

	private boolean useDoubleQuotesForConnectionStringSuffix;
	private boolean useFullyQualifiedNames;

	private String prefixList;
	private String owner;
	private String ownerType; // User or Organization
	private String repository;
	private String pullRequestNumber;
	private String githubToken;
	private String initSQLScriptPath;

	public Session(final String[] args) {
		// ---------------------------------------------------------------------------------------------------------------------
		// GITHUB_OUTPUT:
		// The path on the runner to the file that sets the current step's outputs from workflow
		// commands. The path to this file is unique to the current step and changes for each step
		// in a job. For example, /home/runner/work/_temp/_runner_file_commands/set_output_a50ef383-b063-46d9-9157-57953fc9f3f0.
		// see https://docs.github.com/en/actions/reference/workflows-and-actions/workflow-commands#setting-an-output-parameter
		githubOutput = System.getenv("GITHUB_OUTPUT");
		if(githubOutput == null || githubOutput.isEmpty()) {
			throw new TestPilotException( GITHUB_OUTPUT_MISSING_ENV,
					new IllegalStateException("GITHUB_OUTPUT environment variable is not set") );
		}
		// ---------------------------------------------------------------------------------------------------------------------
		// RUNID:
		// Variable initialized by this GitHub Action from within its action.yml file.
		// env:
		//   RUNID: ${{ github.run_number }}
		// github.run_number: A unique number for each run of a particular workflow in a repository.
		// This number begins at 1 for the workflow's first run, and increments with each new run. This
		// number does not change if you re-run the workflow run.
		// see https://docs.github.com/en/actions/reference/workflows-and-actions/contexts#github-context
		runID = System.getenv("RUNID");
		if(runID == null || runID.isEmpty()) {
			throw new TestPilotException( RUNID_MISSING_ENV,
					new IllegalStateException("RUNID environment variable is not set") );
		}
		// ---------------------------------------------------------------------------------------------------------------------
		// JOBID:
		// The check run ID of the current job.
		// env:
		//   JOBID: ${{ job.check_run_id }}
		// job.check_run_id: The check run ID of the current job.
		// see https://docs.github.com/en/actions/reference/workflows-and-actions/contexts#job-context
		jobID = System.getenv("JOBID");
		// ---------------------------------------------------------------------------------------------------------------------
		// API_HOST:
		// URL targeting the private internal REST API endpoints to create and delete a user schema to be used to
		// connect to the database to test the framework with. This environment variable is not exposed (read or write) to
		// end users. It is also masked from standard GitHub Action log output.
		apiHOST = System.getenv("API_HOST");
		// ---------------------------------------------------------------------------------------------------------------------
		// TESTPILOT_TOKEN:
		// OAuth2 client secret to use for accessing the private internal REST API endpoints to create and delete a user schema.
		// This environment variable is not exposed (read or write) to end users. It is also masked from standard GitHub Action log output.
		token = System.getenv("TESTPILOT_TOKEN");
		// ---------------------------------------------------------------------------------------------------------------------
		// TESTPILOT_CLIENT_ID:
		// OAuth2 client id to use for accessing the private internal REST API endpoints to create and delete a user schema.
		// This environment variable is not exposed (read or write) to end users. It is also masked from standard GitHub Action log output.
		clientId = System.getenv("TESTPILOT_CLIENT_ID");

		analyzeCommandLineParameters(args);
	}

	/**
	 * Parse command line parameters.
	 * Usage is displayed in the case an argument is unknown.
	 *
	 * @param args array containing CLI parameters
	 */
	private void analyzeCommandLineParameters(final String[] args) {
		for (int i = 0; i < args.length; i++) {
			final String arg = args[i].toLowerCase();

			switch (arg) {
				case "--help":
				case "-h":
				case "-?":
					displayUsage();
					System.exit(0);
					break;

				case "--create":
					action = CREATE;
					break;

				case "--delete":
					action = DELETE;
					break;

				case "--create-registration-token":
					action = CREATE_REGISTRATION_TOKEN;
					break;

				case "--github-token":
					if (i + 1 < args.length) {
						githubToken = args[++i];
					}
					else {
						throw new TestPilotException(USER_MISSING_PARAMETER,
								new IllegalArgumentException("Missing value for --github-token parameter"));
					}
					break;

				case "--user":
					if (i + 1 < args.length) {
						users = args[++i];

						if(users.length() > MAX_USERS_LENGTH) {
							throw new TestPilotException(USER_PARAMETER_TOO_LONG,
									new IllegalArgumentException("Value for --user parameter is too long, maximum length: "+MAX_USERS_LENGTH));
						}
					}
					else {
						throw new TestPilotException(USER_MISSING_PARAMETER,
								new IllegalArgumentException("Missing value for --user parameter"));
					}
					break;

				case "--oci-service":
					if (i + 1 < args.length) {
						try {
							technologyType = args[++i];

							switch (technologyType) {
								case "autonomous-transaction-processing-serverless-19c":
								case "autonomous-transaction-processing-serverless":
								case "autonomous-transaction-processing-serverless-26ai":
								case "base-database-service-19c":
								case "base-database-service-21c":
								case "base-database-service-26ai":
								case "base-database-service-26ai-rac":
									break;

								default:
									throw new IllegalArgumentException(technologyType);
							}
						}
						catch (IllegalArgumentException iae) {
							throw new TestPilotException(WRONG_OCI_SERVICE_PARAMETER,
									new IllegalArgumentException("--oci-service must be either autonomous-transaction-processing-serverless-19c, autonomous-transaction-processing-serverless-26ai, base-database-service-19c, base-database-service-21c, base-database-service-26ai, or base-database-service-26ai-rac"));
						}
					}
					else {
						throw new TestPilotException(OCI_SERVICE_MISSING_PARAMETER, new IllegalArgumentException("Missing value for --oci-service parameter"));
					}
					break;

				case "--connection-string-format":
					if (i + 1 < args.length) {
						final String temp = args[++i];

						if("tns".equalsIgnoreCase(temp)) {
							connectionStringFormat = ConnectionStringFormat.TNS;
						} else {
							connectionStringFormat = ConnectionStringFormat.EASY_CONNECT;
						}
					}
					else {
						throw new TestPilotException(CONNECTION_STRING_FORMAT_MISSING_PARAMETER,
								new IllegalArgumentException("Missing value for --connection-string-format parameter"));
					}
					break;

				case "--surround-connection-string-with-double-quotes":
					if (i + 1 < args.length) {
						final String temp = args[++i];

						useDoubleQuotesForConnectionStringSuffix = "true".equalsIgnoreCase(temp);
					}
					else {
						throw new TestPilotException(SURROUND_CONNECTION_STRING_WITH_DOUBLE_QUOTES_MISSING_PARAMETER,
								new IllegalArgumentException("Missing value for --surround-connection-string-with-double-quotes parameter"));
					}
					break;

				case "--fully-qualified-names":
					if (i + 1 < args.length) {
						final String temp = args[++i];

						useFullyQualifiedNames = "true".equalsIgnoreCase(temp);
					}
					else {
						throw new TestPilotException(FULLY_QUALIFIED_NAMES_MISSING_PARAMETER,
								new IllegalArgumentException("Missing value for --fully-qualified-names parameter"));
					}
					break;

				case "--skip-testing":
					action = SKIP_TESTING;
					break;

				case "--prefix-list":
					if (i + 1 < args.length) {
						prefixList = args[++i];
					}
					else {
						throw new TestPilotException(PREFIX_LIST_MISSING_PARAMETER,
								new IllegalArgumentException("Missing value for --prefix-list parameter"));
					}
					break;

				case "--owner":
					if (i + 1 < args.length) {
						owner = args[++i];
					}
					else {
						throw new TestPilotException(OWNER_MISSING_PARAMETER,
								new IllegalArgumentException("Missing value for --owner parameter"));
					}
					break;

				case "--owner-type":
					if (i + 1 < args.length) {
						ownerType = args[++i];
					}
					else {
						throw new TestPilotException(OWNER_TYPE_MISSING_PARAMETER,
								new IllegalArgumentException("Missing value for --owner-type parameter"));
					}
					break;

				case "--repository":
					if (i + 1 < args.length) {
						repository = args[++i];
					}
					else {
						throw new TestPilotException(REPOSITORY_MISSING_PARAMETER, new IllegalArgumentException("Missing value for --repository parameter"));
					}
					break;

				case "--pull-request-number":
					if (i + 1 < args.length) {
						pullRequestNumber = args[++i];
					}
					else {
						throw new TestPilotException(PULL_REQUEST_NUMBER_MISSING_PARAMETER, new IllegalArgumentException("Missing value for --pull-request-number parameter"));
					}
					break;

				case "--init-sql-script-path":
					if (i + 1 < args.length) {
						initSQLScriptPath = args[++i];

						if( initSQLScriptPath != null && !initSQLScriptPath.isEmpty() ) {
							// check if file exists, not following links
							if (!Files.exists(Path.of(initSQLScriptPath), LinkOption.NOFOLLOW_LINKS)) {
								throw new TestPilotException(INIT_SQL_SCRIPT_PATH_NOT_FOUND, new IllegalArgumentException("Initialization SQL script \"" + initSQLScriptPath + "\" not found!"));
							}

							// check if file is a folder
							if (Files.isDirectory(Path.of(initSQLScriptPath), LinkOption.NOFOLLOW_LINKS)) {
								throw new TestPilotException(INIT_SQL_SCRIPT_PATH_NOT_A_FILE, new IllegalArgumentException("Initialization SQL script \"" + initSQLScriptPath + "\" must be a file!"));
							}
						}
					}
					else {
						throw new TestPilotException(INIT_SQL_SCRIPT_PATH_MISSING_PARAMETER, new IllegalArgumentException("Missing value for --init-sql-script-path parameter"));
					}
					break;

				default:
					displayUsage();
					//System.out.println("Wrong arg: "+arg);
					throw new TestPilotException(UNKNOWN_COMMAND_LINE_ARGUMENT);
			}
		}
	}

	private void displayUsage() {
		System.out.println("""
				Usage: setup-testpilot <action> <options...>
				
				Action:
				--create: to provision the requested Oracle Cloud Infrastructure service to test
				    Options:
				    --oci-service <value>      OCI service type (autonomous-transaction-processing-serverless-26ai, autonomous-transaction-processing-serverless-19c, base-database-service-26ai, base-database-service-26ai-rac, base-database-service-19c, base-database-service-21c)
				    --user <user>              user name to be used (if several, then comma-separated list without any space)
				    --connection-string-format requested connection string format (easy-connect*, or tns)
				    --surround-connection-string-with-double-quotes tells if the connection string must be surrounded with double quotes (false*, or true)
				    --fully-qualified-names    tells if the database_host and database_service output parameters must be fully qualified (including the domain name) (false*, or true)
				
				--delete: to de-provision the Oracle Cloud Infrastructure service
				    Options:
				    --oci-service <value>      OCI service type (autonomous-transaction-processing-serverless-26ai, autonomous-transaction-processing-serverless-19c, base-database-service-26ai, base-database-service-26ai-rac, base-database-service-19c, base-database-service-21c)
				    --user <user>              user name to be used (if several, then comma separated list without any space)
				
				--create-registration-token: to create a self-hosted runner registration token
					Options:
					--github-token <value>     the github token
				
				--skip-testing
				    Options:
					--owner <owner>            GitHub project owner
					--repository <repository>  GitHub project repository
					--sha <sha>                GitHub commit sha to check
					--prefix-list <p1,p2,...>  comma separated list of prefixes that will NOT trigger tests (can be file and folders)
				""");
	}

	public void run() {
		if (action == null) return;

		switch (action) {
			case CREATE:
				create();
				break;

			case DELETE:
				delete();
				break;

			case CREATE_REGISTRATION_TOKEN:
				createRegistrationToken();
				break;

			case SKIP_TESTING:
				skipTesting();
				break;
		}
	}

    private void createRegistrationToken() {
		if(apiHOST == null || apiHOST.isEmpty()) {
			throw new TestPilotException( API_HOST_MISSING_ENV );
		}
		if(githubToken == null || githubToken.isEmpty()) {
			throw new TestPilotException(CREATE_REGISTRATION_TOKEN_MISSING_TOKEN);
		}
        if(clientId == null || clientId.isEmpty()) {
			throw new TestPilotException(CREATE_REGISTRATION_TOKEN_MISSING_CLIENT_ID);
		}
        if(token == null || token.isEmpty()) {
			throw new TestPilotException(CREATE_REGISTRATION_TOKEN_MISSING_CLIENT_SECRET);
		}

		try
		{
			// -1- retrieve GitHub Action registration token
			//     validity: 60 minutes
			final RegistrationToken registrationToken = getRegistrationToken();

			final String uri = String.format("https://%s/ords/testpilot/tokens/github/provide-registration-token", apiHOST);

			boolean done = false;
			int retryCount = 5;

			do {
				// -2- As we need to store it within Test Pilot, retrieve an OAuth2 token...
				setOAuth2Token();

				// -3- Then store it
				final HttpRequest request = HttpRequest.newBuilder()
						.uri(new URI(uri))
						.headers("Accept", "application/json",
								"Content-Type", "application/json",
								"Pragma", "no-cache",
								"Cache-Control", "no-store",
								"User-Agent", "setup-testpilot/" + Main.VERSION,
								"Authorization", "Bearer " + token)
						.POST(HttpRequest.BodyPublishers.ofString(
								String.format("{\"owner\":\"%s\",\"repository\":\"%s\",\"runID\":\"%s\",\"token\":\"%s\",\"expires_at\":\"%s\"}",
										owner, repository, runID, registrationToken.getToken(), registrationToken.getExpires_at())
						))
						.build();

				try (HttpClient client = HttpClient
						.newBuilder()
						.connectTimeout(Duration.ofSeconds(ONE_MINUTE_TIMEOUT))
						.version(HttpClient.Version.HTTP_1_1)
						.proxy(ProxySelector.getDefault())
						.followRedirects(HttpClient.Redirect.NORMAL)
						.build()) {

					final HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

					if (response.statusCode() == 201) {
						done = true;
					}
					else if(response.statusCode() == 429) {
						// too many requests (rate limiting)
						Thread.sleep(10 * 1000L);
					}
					else if(response.statusCode() == 504) {
						// Gateway time-out (load balancer)
						// retry 5 times with 1 minute time-out each time
						retryCount--;
						if(retryCount == 0) {
							throw new TestPilotException(CREATE_REGISTRATION_TOKEN_REST_ENDPOINT_ISSUE,
									new IllegalStateException("HTTP/S status code: " + response.statusCode(),
											new IllegalStateException(response.body())));
						} else {
							System.out.printf("Gateway time-out, retrying in 10 seconds...%n");
							Thread.sleep(10 * 1000L);
						}
					}
					else {
						throw new TestPilotException(CREATE_REGISTRATION_TOKEN_REST_ENDPOINT_ISSUE,
								new IllegalStateException("HTTP/S status code: " + response.statusCode(),
										new IllegalStateException(response.body())));
					}
				}
			} while(!done);
		} catch (URISyntaxException e) {
			throw new TestPilotException(WRONG_PROVIDE_REGISTRATION_TOKEN_URI, e);
        } catch (IOException | InterruptedException e) {
			throw new TestPilotException(WRONG_PROVIDE_REGISTRATION_TOKEN_REST_CALL, e);
        }
    }

    private RegistrationToken getRegistrationToken() {
		final String uri = String.format("https://api.github.com/%s/actions/runners/registration-token", getRegistrationTokenURIFragment());

		try {
			final HttpRequest request = HttpRequest.newBuilder()
					.uri(new URI(uri))
					.headers(
							"Accept", "application/vnd.github+json",
							"X-GitHub-Api-Version", "2026-03-10",
							"User-Agent", "setup-testpilot/" + Main.VERSION,
							"Authorization", tokenAuth(githubToken))
					.POST(HttpRequest.BodyPublishers.ofString("{}"))
					.build();

			try (HttpClient client = HttpClient
					.newBuilder()
					.connectTimeout(Duration.ofSeconds(ONE_MINUTE_TIMEOUT))
					.version(HttpClient.Version.HTTP_1_1)
					.proxy(ProxySelector.getDefault())
					.followRedirects(HttpClient.Redirect.NORMAL)
					.build()) {

				final HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

				if (response.statusCode() == 201) {
					RegistrationToken registrationToken = new JSON<>(RegistrationToken.class).parse(response.body());
					return registrationToken;
				} else {
					throw new TestPilotException(RETRIEVE_REGISTRATION_TOKEN,
							new IllegalStateException("HTTP/S status code: " + response.statusCode()));
				}
			}
        } catch (URISyntaxException e) {
			throw new TestPilotException(WRONG_CREATE_REGISTRATION_TOKEN_URI, e);
        }
		catch (IOException  | InterruptedException e) {
			throw new TestPilotException(WRONG_CREATE_REGISTRATION_TOKEN_REST_CALL, e);
		}
    }

    private String getRegistrationTokenURIFragment() {
		if( "Organization".equals(ownerType) ) {
			return String.format("orgs/%s",owner);
		} else {
			return String.format("repos/%s/%s",owner,repository);
		}
    }

	private void create() {
		if(apiHOST == null || apiHOST.isEmpty()) {
			throw new TestPilotException( API_HOST_MISSING_ENV );
		}
		if(jobID == null || jobID.isEmpty()) {
			throw new TestPilotException( JOBID_MISSING_ENV );
		}
		if(clientId == null || clientId.isEmpty()) {
			throw new TestPilotException(CLIENT_ID_MISSING_ENV);
		}
		if(token == null || token.isEmpty()) {
			throw new TestPilotException(TOKEN_MISSING_ENV);
		}
		if (users == null || users.isEmpty()) {
			throw new TestPilotException(CREATE_DATABASE_MISSING_USER_NAME);
		}
		if(badChars(users)) {
			throw new TestPilotException(CREATE_DATABASE_WRONG_USER_NAME);
		}
		if (technologyType == null) {
			throw new TestPilotException(CREATE_DATABASE_MISSING_DB_TYPE);
		}

		try {
			final String type = getInternalTechnologyType(technologyType);

			final String uri = String.format("https://%s/ords/testpilot/resources/create", apiHOST);

			boolean done = false;
			int retryCount = 5;

			do {
				setOAuth2Token();

				final HttpRequest request = HttpRequest.newBuilder()
						.uri(new URI(uri))
						.headers("Accept", "application/json",
								"Content-Type", "application/json",
								"Pragma", "no-cache",
								"Cache-Control", "no-store",
								"User-Agent", "setup-testpilot/" + Main.VERSION,
								"Authorization", "Bearer " + token)
						.POST(HttpRequest.BodyPublishers.ofString(
								String.format("{\"runID\":\"%s\",\"jobID\":\"%s\",\"type\":\"%s\",\"user\":[%s],\"init-sql-script\":%s}",
										runID, jobID, type, buildUserList(users,true, false), formatInitSQLScript())
						))
						.build();

				try (HttpClient client = HttpClient
						.newBuilder()
						.connectTimeout(Duration.ofSeconds(ONE_MINUTE_TIMEOUT))
						.version(HttpClient.Version.HTTP_1_1)
						.proxy(ProxySelector.getDefault())
						.followRedirects(HttpClient.Redirect.NORMAL)
						.build()) {

					final HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

					if (response.statusCode() == 200 || response.statusCode() == 201) {
						done = true;

						// retrieve JSON response
						final String jsonInformation = response.body();

						switch (type) {
							case TechnologyType.AUTONOMOUS26AI:
							case TechnologyType.AUTONOMOUS19C: {
								Database database = new JSON<>(Database.class).parse(jsonInformation);
								database = new JSON<>(Database.class).parse(database.getDatabase());

								final String connectionString = connectionStringFormat == ConnectionStringFormat.TNS ?
										String.format("(description=(retry_count=5)(retry_delay=1)(address=(protocol=tcps)(port=1521)(host=%s.oraclecloud.com))(connect_data=(USE_TCP_FAST_OPEN=ON)(service_name=%s_tp.adb.oraclecloud.com))(security=(ssl_server_dn_match=no)))", database.getHost(), database.getService())
										:
										String.format("tcps://%s.oraclecloud.com:1521/%s_tp.adb.oraclecloud.com?retry_count=5&retry_delay=1&oracle.net.useTcpFastOpen=true&ssl_server_dn_match=false", database.getHost(), database.getService());

								writeDatabaseInformationToGitHubOutput(database, connectionString, buildUserList(users,true, true), "tcps", 1521,
										database.getHost()+(useFullyQualifiedNames ?".oraclecloud.com":""), database.getService()+(useFullyQualifiedNames ?"_tp.adb.oraclecloud.com":""));
							}
							break;
							case TechnologyType.DB19C:
							case TechnologyType.DB21C:
							case TechnologyType.DB26AI: {
								Database database = new JSON<>(Database.class).parse(jsonInformation);
								database = new JSON<>(Database.class).parse(database.getDatabase());

								final String connectionString = connectionStringFormat == ConnectionStringFormat.TNS ?
										String.format("(description=(retry_count=3)(retry_delay=1)(address=(protocol=tcp)(port=1521)(host=%s))(connect_data=(service_name=%s)))", database.getHost(), database.getService())
										:
										String.format("%s:1521/%s?retry_count=3&retry_delay=1", database.getHost(), database.getService());

								writeDatabaseInformationToGitHubOutput(database, connectionString, buildUserList(users,true, true), "tcp", 1521, database.getHost(), database.getService());
							}
							break;
							case TechnologyType.DB26AIRAC: {
								Database database = new JSON<>(Database.class).parse(jsonInformation);
								database = new JSON<>(Database.class).parse(database.getDatabase());

								// using scan listener as the host
								final String connectionString = connectionStringFormat == ConnectionStringFormat.TNS ?
										String.format("(description=(connect_timeout=5)(transport_connect_timeout=3)(retry_count=3)(retry_delay=1)(address_list=(load_balance=on)(address=(protocol=tcp)(host=%s)(port=1521)))(connect_data=(service_name=%s)))", database.getHost(), database.getService())
										:
										String.format("%s:1521/%s?retry_count=3&retry_delay=1", database.getHost(), database.getService());

								writeDatabaseInformationToGitHubOutput(database, connectionString, buildUserList(users,true, true), "tcp", 1521, database.getHost(), database.getService());
							}
							break;
						}

						if (githubOutput != null) {
							try (PrintWriter out = new PrintWriter(new BufferedOutputStream(new FileOutputStream(githubOutput, true)))) {
								out.println("create=ok");
							}
						}
					}
					else if(response.statusCode() == 429) {
						// too many requests (rate limiting)
						Thread.sleep(10 * 1000L);
					}
					else if(response.statusCode() == 504) {
						// Gateway time-out (load balancer)
						// retry 5 times with 1 minute time-out each time
						retryCount--;
						if(retryCount == 0) {
							if(githubOutput != null) {
								try (PrintWriter out = new PrintWriter(new BufferedOutputStream(new FileOutputStream(githubOutput, true)))) {
									out.println("create=ko");
								}
							}

							throw new TestPilotException(CREATE_DATABASE_REST_ENDPOINT_ISSUE,
									new IllegalStateException("HTTP/S status code: " + response.statusCode(),
											new IllegalStateException(response.body())));
						} else {
							System.out.printf("Gateway time-out, retrying in 10 seconds...%n");
							Thread.sleep(10 * 1000L);
						}
					}
					else {
						if(githubOutput != null) {
							try (PrintWriter out = new PrintWriter(new BufferedOutputStream(new FileOutputStream(githubOutput, true)))) {
								out.println("create=ko");
							}
						}

						throw new TestPilotException(CREATE_DATABASE_REST_ENDPOINT_ISSUE,
								new IllegalStateException("HTTP/S status code: " + response.statusCode(),
										new IllegalStateException(response.body())));
					}
				}
			} while(!done);
		}
		catch (URISyntaxException e) {
			if (githubOutput != null) {
				try (PrintWriter out = new PrintWriter(new BufferedOutputStream(new FileOutputStream(githubOutput, true)))) {
					out.println("delete=ko");
				}
				catch(IOException ignored) {}
			}

			throw new TestPilotException(WRONG_MAIN_CONTROLLER_URI, e);
		}
		catch (IOException | InterruptedException e) {
			if (githubOutput != null) {
				try (PrintWriter out = new PrintWriter(new BufferedOutputStream(new FileOutputStream(githubOutput, true)))) {
					out.println("delete=ko");
				}
				catch(IOException ignored) {}
			}

			throw new TestPilotException(WRONG_MAIN_CONTROLLER_REST_CALL, e);
		}
	}

	private static int countQuotes(final String s) {
		int count = 0;
		int dashes = 0;
		for (int i = 0; i < s.length(); i++) {
			switch( s.charAt(i) )
			{
				case '-':
					dashes++;
					// inside one line comment
					if(dashes == 2) {
						while(i < s.length() && s.charAt(i) != '\n') { i++; }
						dashes = 0;
					}
					break;

				case '\'': count++;
					break;
			}
		}
		return count;
	}

	private static void validateAuthorizedStatementType(final String sql) {
		for (String sqlLine : sql.split("\\n")) {
			final String s = sqlLine.trim();
			// single line comments or empty
			if (s.isEmpty() || s.startsWith("--")) continue;

			if (s.startsWith("select ")) return;
			if (s.startsWith("insert into ")) return;
			if (s.startsWith("update ")) return;
			if (s.startsWith("delete ")) return;
			if (s.startsWith("merge into ")) return;
			if (s.startsWith("create table ")) return;
			if (s.startsWith("create json collection table ")) return;
			if (s.startsWith("create immutable table ")) return;
			if (s.startsWith("create blockchain table ")) return;
			if (s.startsWith("create index ")) return;
			if (s.startsWith("create view ")) return;
			if (s.startsWith("create materialized view ")) return;
			if (s.startsWith("commit")) return;
			if (s.startsWith("declare")) return;
			if (s.startsWith("begin")) return;

			break;
		}

		if(sql.trim().isEmpty()) return;

		throw new TestPilotException(UNAUTHORIZED_SQL_STATEMENT_IN_INIT_SQL_SCRIPT,
				new IllegalArgumentException("Following SQL statement is not authorized for SQL initialization script:\n [" + sql+"]"));
	}

	private String formatInitSQLScript() {
        if(initSQLScriptPath == null || initSQLScriptPath.isEmpty()) {
			return "null";
		}

		try {
			final long fileSize = Files.size(Path.of(initSQLScriptPath));
			if(fileSize > 32611L) {
				throw new TestPilotException(INIT_SQL_SCRIPT_PATH_TOO_BIG, new IllegalArgumentException("Initialization SQL script ("+fileSize+" bytes) is larger than 32,611 bytes!"));
			}
			final String sqlContent = Files.readString(Path.of(initSQLScriptPath), StandardCharsets.UTF_8).replaceAll("\\r", "").replaceAll("\\t", "\\\\\t").replaceAll("\"", "\\\\\"");

			// validate and format the SQL script
			final StringBuilder sql = new StringBuilder("\"");

			// used to properly manage SQL strings containing ';' char
			int countedQuotes = 0;
			String s = "";

			for (String statement : sqlContent.split(";\\n/|;")) {
				if (countedQuotes == 0) {
					s = statement.trim();
				} else {
					countedQuotes = 0;
					s += ";" + statement.trim();
				}

				countedQuotes += countQuotes(s);
				if(countedQuotes % 2 == 1) {
					continue;
				} else {
					countedQuotes = 0;
				}

				validateAuthorizedStatementType(s.toLowerCase());

				sql.append(s);

				if (statement.trim().toLowerCase().endsWith("end")) {
					// PL/SQL anonymous block
					sql.append(";\n/\n");
				} else {
					sql.append(';');
				}
			}

			sql.append("\"");

			return sql.toString().replaceAll("\\n", "\\\\n");
		} catch (IOException e) {
			throw new TestPilotException(INIT_SQL_SCRIPT_PATH_IO_ERROR, e);
        }
    }

	private void writeDatabaseInformationToGitHubOutput(Database database, String connectionString, String users, String protocol, int port, String hostname, String serviceName) throws FileNotFoundException {
		if (githubOutput != null) {
			try (PrintWriter out = new PrintWriter(new BufferedOutputStream(new FileOutputStream(githubOutput, true)))) {
				System.out.printf("::add-mask::%s%n", database.getPassword());
				if(useDoubleQuotesForConnectionStringSuffix){
					out.printf("""
								database_protocol=%s
								database_host=%s
								database_port=%d
								database_service=%s
								database_user=%s
								database_password=%s
								database_version=%s
								connection_string_suffix="%s"%n""",
							protocol, hostname, port, serviceName, users, database.getPassword(), database.getVersion(),
							connectionString);
				} else {
					out.printf("""
								database_protocol=%s
								database_host=%s
								database_port=%d
								database_service=%s
								database_user=%s
								database_password=%s
								database_version=%s
								connection_string_suffix=%s%n""",
							protocol, hostname, port, serviceName, users, database.getPassword(), database.getVersion(),
							connectionString);
				}
			}
		}
	}

	private void delete() {
		if(apiHOST == null || apiHOST.isEmpty()) {
			throw new TestPilotException( API_HOST_MISSING_ENV );
		}
		if(jobID == null || jobID.isEmpty()) {
			throw new TestPilotException( JOBID_MISSING_ENV );
		}
		if(clientId == null || clientId.isEmpty()) {
			throw new TestPilotException(CLIENT_ID_MISSING_ENV);
		}
		if(token == null || token.isEmpty()) {
			throw new TestPilotException(TOKEN_MISSING_ENV);
		}
		if (users == null || users.isEmpty()) {
			throw new TestPilotException(DROP_DATABASE_MISSING_USER_NAME);
		}
		if(badChars(users)) {
			throw new TestPilotException(DROP_DATABASE_WRONG_USER_NAME);
		}
		if (technologyType == null) {
			throw new TestPilotException(DROP_DATABASE_MISSING_DB_TYPE);
		}

		try {
			final String type = getInternalTechnologyType(technologyType);

			final String uri = String.format("https://%s/ords/testpilot/resources/delete", apiHOST);

			boolean done = false;

			do {
				setOAuth2Token();

				final HttpRequest request = HttpRequest.newBuilder()
						.uri(new URI(uri))
						.headers("Accept", "application/json",
								"Content-Type", "application/json",
								"Pragma", "no-cache",
								"Cache-Control", "no-store",
								"User-Agent", "setup-testpilot/" + Main.VERSION,
								"Authorization", "Bearer " + token)
						.POST(HttpRequest.BodyPublishers.ofString(
								String.format("{\"runID\":\"%s\",\"jobID\":\"%s\",\"type\":\"%s\",\"user\":[%s]}",
										runID, jobID, type, buildUserList(users,false, false))
						))
						.build();

				try (HttpClient client = HttpClient
						.newBuilder()
						.connectTimeout(Duration.ofSeconds(TEN_MINUTES_TIMEOUT))
						.version(HttpClient.Version.HTTP_1_1)
						.proxy(ProxySelector.getDefault())
						.followRedirects(HttpClient.Redirect.NORMAL)
						.build()) {

					final HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

					if (response.statusCode() == 200 || response.statusCode() == 204) {
						done = true;
						if (githubOutput != null) {
							try (PrintWriter out = new PrintWriter(new BufferedOutputStream(new FileOutputStream(githubOutput, true)))) {
								out.println("delete=ok");
							}
						}
					}
					else if(response.statusCode() == 429) {
						// too many requests (rate limiting)
						Thread.sleep(10 * 1000L);
					}
					else if(response.statusCode() == 503) {
						// ORA-01940: cannot drop a user that is currently connected
						Thread.sleep(10 * 1000L);
					}
					else if(response.statusCode() == 504) {
						// time out after 10 minutes trying to delete the database
						done = true;
						if(githubOutput != null) {
							try (PrintWriter out = new PrintWriter(new BufferedOutputStream(new FileOutputStream(githubOutput, true)))) {
								out.println("delete=ko");
							}
						}
					}
					else {
						if (githubOutput != null) {
							try (PrintWriter out = new PrintWriter(new BufferedOutputStream(new FileOutputStream(githubOutput, true)))) {
								out.println("delete=ko");
							}
						}

						throw new TestPilotException(DROP_DATABASE_REST_ENDPOINT_ISSUE,
								new IllegalStateException("HTTP/S status code: " + response.statusCode()));
					}
				}
			} while(!done);
		}
		catch (URISyntaxException e) {
			if(githubOutput != null) {
				try (PrintWriter out = new PrintWriter(new BufferedOutputStream(new FileOutputStream(githubOutput, true)))) {
					out.println("delete=ko");
				}
				catch(IOException ignored) {}
			}

			throw new TestPilotException(WRONG_MAIN_CONTROLLER_URI, e);
		}
		catch (IOException | InterruptedException e) {
			if(githubOutput != null) {
				try (PrintWriter out = new PrintWriter(new BufferedOutputStream(new FileOutputStream(githubOutput, true)))) {
					out.println("delete=ko");
				}
				catch(IOException ignored) {}
			}

			throw new TestPilotException(WRONG_MAIN_CONTROLLER_REST_CALL, e);
		}
	}

	private boolean badChars(final String users) {
		for(int i = 0; i < users.length(); i++) {
			final char c = users.charAt(i);
			if( !((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || c == '_' || c == ',' || c == '-' || c == ':' || c == '.' || (c >= '0' && c <= '9')) ) return true;
		}
		return false;
	}

	private void setOAuth2Token() throws URISyntaxException, IOException, InterruptedException {
		final String uri = String.format("https://%s/ords/testpilot/oauth/token", apiHOST);

		final HttpRequest request = HttpRequest.newBuilder()
				.uri(new URI(uri))
				.headers("Accept", "application/json",
						"Content-Type", "application/x-www-form-urlencoded",
						"Pragma", "no-cache",
						"Cache-Control", "no-store",
						"User-Agent", "setup-testpilot/" + Main.VERSION,
						"Authorization", basicAuth())
				.POST(HttpRequest.BodyPublishers.ofString("grant_type=client_credentials"))
				.build();

		try (HttpClient client = HttpClient
				.newBuilder()
				.connectTimeout(Duration.ofSeconds(ONE_MINUTE_TIMEOUT))
				.version(HttpClient.Version.HTTP_1_1)
				.proxy(ProxySelector.getDefault())
				.followRedirects(HttpClient.Redirect.NORMAL)
				.build()) {

			final HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

			if (response.statusCode() == 200) {
				OAuthToken oauthToken = new JSON<>(OAuthToken.class).parse(response.body());
				token = oauthToken.getAccess_token();
			}
			else {
				throw new TestPilotException(RETRIEVE_OAUTH2_TOKEN,
						new IllegalStateException("HTTP/S status code: " + response.statusCode()));
			}
		}
	}

	private String buildUserList(final String users, boolean create, boolean includeRunId) {
		final StringBuilder sb = new StringBuilder();
		int i = 0;
		final String[] usersArray = users.split(",");
		if(usersArray.length > MAX_USERS) {
			throw new TestPilotException(TOO_MANY_USERS_PROVIDED);
		}
		for (String user : usersArray) {
			if(user.isEmpty() || user.length() > MAX_USER_LENGTH) {
				throw new TestPilotException(create ? CREATE_DATABASE_WRONG_USER_NAME_LENGTH : DROP_DATABASE_WRONG_USER_NAME_LENGTH);
			}
			if (i > 0) {
				sb.append(',');
			}
			sb.append("\"").append(user).append(includeRunId?"_"+runID:"").append("\"");
			i++;
		}

		return sb.toString();
	}

	private String getInternalTechnologyType(final String technologyType) {
		return switch (technologyType) {
			case "autonomous-transaction-processing-serverless-19c" -> TechnologyType.AUTONOMOUS19C;
			case "autonomous-transaction-processing-serverless", "autonomous-transaction-processing-serverless-26ai" -> TechnologyType.AUTONOMOUS26AI;
			case "base-database-service-19c" -> TechnologyType.DB19C;
			case "base-database-service-21c" -> TechnologyType.DB21C;
			case "base-database-service-26ai" -> TechnologyType.DB26AI;
			case "base-database-service-26ai-rac" -> TechnologyType.DB26AIRAC;
			default -> throw new TestPilotException(CREATE_DATABASE_MISSING_DB_TYPE);
		};
	}

	private String basicAuth() {
		return String.format("Basic %s", Base64.getEncoder().encodeToString((String.format("%s:%s", clientId, token)).getBytes()));
	}

	private String tokenAuth(final String token) {
		return String.format("token %s", token);
	}

	/**
	 * Analyze the list of files present inside the commit(s) of a PR and compare it
	 * with a list of files and folder prefixes that must not trigger any
	 * build and test (example: documentation). In that case, the response
	 * is clear: no need to build.
	 */
	private void skipTesting() {
		if (owner == null || owner.isEmpty()) {
			throw new TestPilotException(SKIP_TESTING_MISSING_OWNER);
		}
		if (repository == null || repository.isEmpty()) {
			throw new TestPilotException(SKIP_TESTING_MISSING_REPOSITORY);
		}
		if (pullRequestNumber == null || pullRequestNumber.isEmpty()) {
			throw new TestPilotException(SKIP_TESTING_MISSING_PULL_REQUEST_NUMBER);
		}
		if (prefixList == null || prefixList.isEmpty()) {
			throw new TestPilotException(SKIP_TESTING_MISSING_PREFIX_LIST);
		}

		try {
			final String uri = String.format("https://api.github.com/repos/%s/%s/pulls/%s/commits", owner, repository, pullRequestNumber);

			final HttpRequest request = HttpRequest.newBuilder()
					.uri(new URI(uri))
					.headers("Accept", "application/vnd.github+json",
							"Pragma", "no-cache",
							"Cache-Control", "no-store",
							"User-Agent", "setup-testpilot/" + Main.VERSION)
					.GET()
					.build();

			try (HttpClient client = HttpClient
					.newBuilder()
					.version(HttpClient.Version.HTTP_1_1)
					.proxy(ProxySelector.getDefault())
					.followRedirects(HttpClient.Redirect.NORMAL)
					.build()) {

				final HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

				if (response.statusCode() == 200) {
					// prepare prefixes
					final String[] prefixes = prefixList.split(",");

					final GitHubPullRequestCommits[] commits = new JSONArray<>(GitHubPullRequestCommits[].class).parse(response.body());

					System.out.println("Pull Request contains "+commits.length+" commit(s).");

					int totalFilesNumber = 0;
					int totalFilesMatchingAnyPrefix = 0;

					for(GitHubPullRequestCommits commit : commits) {
						final HttpRequest committedFilesRequest = HttpRequest.newBuilder()
								.uri(new URI(commit.getUrl()))
								.headers("Accept", "application/vnd.github+json",
										"Pragma", "no-cache",
										"Cache-Control", "no-store",
										"User-Agent", "setup-testpilot/" + Main.VERSION)
								.GET()
								.build();

						final HttpResponse<String> committedFilesResponse = client.send(committedFilesRequest, HttpResponse.BodyHandlers.ofString());

						if (committedFilesResponse.statusCode() == 200) {
							final GitHubCommittedFiles files = new JSON<>(GitHubCommittedFiles.class).parse(committedFilesResponse.body());

							totalFilesNumber += files.getFiles().length;

							for (GitHubFilename filename : files.getFiles()) {
								final String filenameToTest = filename.getFilename();
								for (String prefix : prefixes) {
									if (filenameToTest.startsWith(prefix)) {
										totalFilesMatchingAnyPrefix++;
										break;
									}
								}
							}
						}
					}

					System.out.println("File(s) analyzed: "+totalFilesNumber+".");
					System.out.println("File(s) matching avoidance prefix(es): "+totalFilesMatchingAnyPrefix+".");

					if (totalFilesNumber == totalFilesMatchingAnyPrefix) {
						System.out.println("Safe to skip tests? ==> YES");
						if(githubOutput != null) {
							try (PrintWriter out = new PrintWriter(new BufferedOutputStream(new FileOutputStream(githubOutput, true)))) {
								out.println("skip_tests=yes");
							}
						}
						System.exit(0);
					}
					else {
						System.out.println("Safe to skip tests? ==> NO");
						if(githubOutput != null) {
							try (PrintWriter out = new PrintWriter(new BufferedOutputStream(new FileOutputStream(githubOutput, true)))) {
								out.println("skip_tests=no");
							}
						}
						System.exit(0);
					}

				}
				else {
					throw new TestPilotException(SKIP_TESTING_REST_ENDPOINT_ISSUE,
							new IllegalStateException("HTTP/S status code: " + response.statusCode()));
				}
			}
		}
		catch (URISyntaxException e) {
			throw new TestPilotException(SKIP_TESTING_WRONG_URI, e);
		}
		catch (IOException | InterruptedException e) {
			throw new TestPilotException(SKIP_TESTING_WRONG_REST_CALL, e);
		}
	}
}
