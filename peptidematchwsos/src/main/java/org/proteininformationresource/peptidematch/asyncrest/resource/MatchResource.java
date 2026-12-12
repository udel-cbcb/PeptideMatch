package org.proteininformationresource.peptidematch.asyncrest.resource;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadPoolExecutor;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.FormParam;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.GenericEntity;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.UriBuilder;
import jakarta.ws.rs.core.UriInfo;

import org.apache.log4j.Logger;
import com.fasterxml.jackson.core.JsonParseException;
import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.proteininformationresource.peptidematch.asyncrest.model.Job;
import org.proteininformationresource.peptidematch.asyncrest.model.Log;
import org.proteininformationresource.peptidematch.asyncrest.model.Match;
import org.proteininformationresource.peptidematch.asyncrest.model.Query;
import org.proteininformationresource.peptidematch.asyncrest.model.Report;
import org.proteininformationresource.peptidematch.asyncrest.service.MatchService;

@Path("/")
//@Consumes(MediaType.APPLICATION_JSON)
//@Produces(MediaType.APPLICATION_JSON)
public class MatchResource {
	static Logger logger = Logger.getLogger(MatchResource.class);

	public MatchResource() {
		super();
		// TODO Auto-generated constructor stub
	}

	@POST
	@Consumes(MediaType.APPLICATION_FORM_URLENCODED)
	public Response postQuery(@Context HttpServletRequest request,
			@Context UriInfo uriInfo, @FormParam("peps") String peps, @FormParam("taxIds") String taxIds,
			@FormParam("lEQi") String lEQi, @FormParam("swissprot") String swissprot, @FormParam("spOnly") String spOnly,
			@FormParam("isoform") String isoform, @FormParam("format") String format,
			@FormParam("index") String indexName) {
		logger.info("POST query received: " + peps + " " + taxIds + " " + lEQi + " " + swissprot + " " + isoform + " " + format + " " + indexName);
		List<String> queryPeptides = new ArrayList<String>();
		List<Integer> queryTaxonIds = new ArrayList<Integer>();
		String equiv = "";
		
		if(peps != null && peps.length() > 0) {
			String[] pepList = peps.split("\n");
			for(int i = 0; i < pepList.length; i++) {
				String pep = pepList[i].trim();
				String[] commaSeparatedPeps = pep.split(",");
				for(int j = 0; j < commaSeparatedPeps.length; j++) {
					queryPeptides.add(commaSeparatedPeps[j].trim());
				}
			}
		}
		
		if(taxIds != null && taxIds.length() > 0) {
			String[] taxIdList = taxIds.split("\n");
			for(int i = 0; i < taxIdList.length; i++) {
				String tax = taxIdList[i].trim();
				String[] commaSeparatedTaxIds = tax.split(",");
				for(int j = 0; j < commaSeparatedTaxIds.length; j++) {
					queryTaxonIds.add(Integer.parseInt(commaSeparatedTaxIds[j].trim()));
				}
			}
		}
		
		if(lEQi != null && (lEQi.toUpperCase().equals("ON") || lEQi.toUpperCase().equals("Y"))) {
			equiv = "Y";
		}
		else {
			equiv = "N";
		}

		String spFilter = "N";
		// "spOnly" is the parameter name used by the production service; "swissprot" is also accepted.
		if(isTrueFlag(spOnly) || isTrueFlag(swissprot)) {
			spFilter = "Y";
		}

		String isoFilter = "";
		if(isoform != null && (isoform.toUpperCase().equals("N") || isoform.toUpperCase().equals("NO"))) {
			isoFilter = "N";
		} else if(isoform != null && (isoform.toUpperCase().equals("Y") || isoform.toUpperCase().equals("YES"))) {
			isoFilter = "Y";
		}

		String outputFormat = "ac";
		if(format != null && format.toUpperCase().equals("JSON")) {
			outputFormat = "json";
		}
		
		// Default to "peptidematch_current" alias if no index specified
		String idxName = (indexName != null && !indexName.isEmpty()) ? indexName : "peptidematch_current";
		
		Query query = new Query(queryPeptides, queryTaxonIds, equiv, spFilter, isoFilter, outputFormat, idxName);
		
		Job job = createJob(request);
		URI jobUri = UriBuilder.fromUri(uriInfo.getBaseUri()).path("jobs")
				.path(job.getJobId()).build();
		System.out.println("jobUri: " + jobUri);
		Response response = Response.accepted().location(jobUri).build();
		Properties prop = getProperties();

		ThreadPoolExecutor executor = (ThreadPoolExecutor) Executors
				.newCachedThreadPool();
		MatchService matchService = new MatchService(query, job, prop);
		matchService.writeParameters();
		executor.execute(matchService);
		executor.shutdown();
		return response;
	}

	@GET
	@Path("/jobs/{jobId}")
	public Response getJobStatus(@PathParam("jobId") String jobId,
			@Context UriInfo uriInfo) {
		return getJobStatusWithFormat(jobId, uriInfo, null);
	}

	@GET
	@Path("/jobs/{jobId}/{format}")
	public Response getJobStatusWithFormat(@PathParam("jobId") String jobId,
			@Context UriInfo uriInfo, @PathParam("format") String format) {
		if ("parameters".equals(format)) {
			return getJobParameters(jobId, uriInfo);
		}
		Properties prop = getProperties();
		//String cwd = prop.getProperty("workdir") + File.separator + jobId;
		String workDir = prop.getProperty("workdir");
		String cwd = workDir + File.separator + jobId.substring(2, 10);
		String logFile = cwd + File.separator + jobId+ File.separator+ "log.json";
		
		String reportFile = cwd + File.separator + jobId + File.separator + "report.txt";
		String reportJsonFile = cwd + File.separator + jobId + File.separator + "report.json";
		ObjectMapper mapper = new ObjectMapper();
		Job job = null;

		File f = new File(logFile);
		if (f.exists()) {
			try {
				job = mapper.readValue(new File(logFile), Job.class);
			} catch (JsonParseException e) {
				e.printStackTrace();
			} catch (JsonMappingException e) {
				e.printStackTrace();
			} catch (IOException e) {
				e.printStackTrace();
			}
			
			if (!job.getStatus().equals("Finished")) {
				System.out.println(new Date() + " running " + job.getJobId() + " " + job.getStatus());
				URI jobUri = UriBuilder.fromUri(uriInfo.getBaseUri()).path("jobs")
						.path(jobId).build();
				Response response = Response.seeOther(jobUri)//.link(jobUri, "job")
						.header("Retry-After", 30).build();
				return response;
			} else {
				String result = "";
				File reportFileActual = new File(reportFile);
				File jsonFileActual = new File(reportJsonFile);

				if ("json".equals(format) && jsonFileActual.exists()) {
					try {
						result = new String(Files.readAllBytes(Paths.get(reportJsonFile)));
						Response response = Response.ok(result).type(MediaType.APPLICATION_JSON).build();
						return response;
					} catch (IOException e) {
						e.printStackTrace();
					}
				}

				if (reportFileActual.exists()) {
					try {
						result = new String(Files.readAllBytes(Paths.get(reportFile)));
					} catch (IOException e) {
						e.printStackTrace();
					}
					Response response = Response.ok(result).build();
					return response;
				}
				else {
					logger.error(reportFile + " does not exist");
					Response response = Response.status(404).build();
					return response;
				}
			}

		}
		else {
			logger.error(logFile + " does not exist");
			URI jobUri = UriBuilder.fromUri(uriInfo.getBaseUri()).path("jobs")
					.path(jobId).build();
			Response response = Response.seeOther(jobUri)//.link(jobUri, "job")
					.header("Retry-After", 30).build();
			return response;
		}
		
	}

	@GET
	@Path("/reports/{jobId}")
	public Response getReport(@PathParam("jobId") String jobId,
			@Context UriInfo uriInfo) {

		Properties prop = getProperties();
		String workDir = prop.getProperty("workdir");
		String cwd = workDir + File.separator + jobId.substring(2, 9);
		String reportFile = cwd + File.separator + jobId + File.separator + "report.json";
		ObjectMapper mapper = new ObjectMapper();
		Report report = null;
		File f = new File(reportFile);
		if (f.exists()) {
			try {
				report = mapper.readValue(new File(reportFile), Report.class);
			} catch (JsonParseException e) {
				e.printStackTrace();
			} catch (JsonMappingException e) {
				e.printStackTrace();
			} catch (IOException e) {
				e.printStackTrace();
			}

			GenericEntity<List<Match>> entity = new GenericEntity<List<Match>>(
					report.getMatchList()) {
			};
			Response response = Response.ok(entity).build();

			return response;
		}
		else {
			logger.error(reportFile + " does not exist");
			Response response = Response.status(404).build();
			return response;
		}
	}

	private static boolean isTrueFlag(String value) {
		return value != null && (value.equalsIgnoreCase("Y") || value.equalsIgnoreCase("ON"));
	}

	/** GET /jobs/{jobId}/parameters: the query parameters of a job, as plain text. */
	private Response getJobParameters(String jobId, UriInfo uriInfo) {
		if (jobId == null || jobId.length() < 10) {
			return Response.status(404).build();
		}
		String workDir = getProperties().getProperty("workdir");
		File jobDir = new File(workDir + File.separator + jobId.substring(2, 10) + File.separator + jobId);
		if (!jobDir.exists()) {
			// Same as the production service: an unknown job is treated as not started yet.
			URI jobUri = UriBuilder.fromUri(uriInfo.getBaseUri()).path("jobs").path(jobId).build();
			return Response.seeOther(jobUri).header("Retry-After", 30).build();
		}
		File f = new File(jobDir, "parameters.txt");
		if (!f.exists()) {
			return Response.status(404).build();
		}
		try {
			String text = new String(Files.readAllBytes(f.toPath()));
			return Response.ok(text, MediaType.TEXT_PLAIN).build();
		} catch (IOException e) {
			logger.error("Cannot read " + f, e);
			return Response.status(500).build();
		}
	}

	private Job createJob(HttpServletRequest request) {
		HttpSession session = request.getSession(true);
		//UUID uid = UUID.fromString("38400000-8cf0-11bd-b23e-10b96e4ef00d");  
		Date jobStart = new Date();
		String date = new SimpleDateFormat("yyyyMMdd").format(jobStart);
		Job job = new Job();
		//job.setJobId("PM" + date + session.getId());
		job.setJobId("PM" + date + UUID.randomUUID().toString().replaceAll("-", ""));
		job.setStartTime(new SimpleDateFormat("yyyy-MM-dd hh:mm:ss")
				.format(jobStart));
		job.setStatus("Started");
		job.setEndTime("");
		job.setJobLogs(new ArrayList<Log>());

		return job;
	}

	private Properties getProperties() {
		InputStream inputStream;
		Properties prop = null;
		try {
			prop = new Properties();
			String propFileName = "config.properties";

			inputStream = getClass().getClassLoader().getResourceAsStream(
					propFileName);

			if (inputStream != null) {
				prop.load(inputStream);

			} else {
				throw new FileNotFoundException("property file '"
						+ propFileName + "' not found in the classpath");
			}
			inputStream.close();
		} catch (Exception e) {
			e.printStackTrace();
		}
		return prop;
	}
}
