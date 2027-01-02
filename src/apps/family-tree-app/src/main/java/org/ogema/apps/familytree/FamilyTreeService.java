/**
 * Copyright 2011-2018 Fraunhofer-Gesellschaft zur Förderung der angewandten Wissenschaften e.V.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.ogema.apps.familytree;

import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.TimeZone;

import org.json.JSONArray;
import org.json.JSONObject;
import org.ogema.core.logging.OgemaLogger;
import org.ogema.core.model.Resource;
import org.ogema.core.model.ResourceList;
import org.ogema.core.model.simple.IntegerResource;
import org.ogema.core.model.simple.StringResource;
import org.ogema.core.model.simple.TimeResource;
import org.ogema.model.familytree.FamilyTree;
import org.ogema.model.familytree.ParentChildRelation;
import org.ogema.model.familytree.Partnership;
import org.ogema.model.familytree.Person;

/**
 * Backend logic for reading and modifying the {@link FamilyTree} resource.
 * <p>
 * All modifications are serialized and broadcast to registered
 * {@link TreeUpdateListener}s after the resource graph has been updated.
 */
public class FamilyTreeService {

	public interface TreeUpdateListener {
		void onTreeChanged(String event, String entityId, String message);
	}

	public static class PersonNotFoundException extends RuntimeException {
		private static final long serialVersionUID = 1L;

		public PersonNotFoundException(String message) {
			super(message);
		}
	}

	private final Object lock = new Object();
	private final FamilyTree tree;
	private final FamilyTreeImageStore imageStore;
	private final OgemaLogger logger;
	private final int webSocketPort;
	private volatile TreeUpdateListener updateListener;
	private volatile long revision = 0;

	public FamilyTreeService(FamilyTree tree, FamilyTreeImageStore imageStore, OgemaLogger logger,
			int webSocketPort) {
		this.tree = tree;
		this.imageStore = imageStore;
		this.logger = logger;
		this.webSocketPort = webSocketPort;
		synchronized (lock) {
			if (!tree.isActive()) {
				tree.activate(false);
			}
			ensureList(tree.persons());
			ensureList(tree.parentChildRelations());
			ensureList(tree.partnerships());
		}
	}

	public void setUpdateListener(TreeUpdateListener listener) {
		this.updateListener = listener;
	}

	public int getWebSocketPort() {
		return webSocketPort;
	}

	public String getTreeId() {
		return tree.getName();
	}

	public String getTreeName() {
		synchronized (lock) {
			return getString(tree.name());
		}
	}

	public String getTreeResourcePath() {
		return tree.getPath();
	}

	public long getRevision() {
		return revision;
	}

	public JSONObject updateMetadata(JSONObject payload) {
		if (payload == null) {
			throw new IllegalArgumentException("JSON-Objekt erwartet");
		}
		synchronized (lock) {
			if (payload.has("name")) {
				final String name = optString(payload, "name");
				if (name.isEmpty()) {
					throw new IllegalArgumentException("Name darf nicht leer sein");
				}
				setString(tree.name(), name);
			}
			if (payload.has("description")) {
				setString(tree.description(), optString(payload, "description"));
			}
			if (!tree.isActive()) {
				tree.activate(true);
			}
			revision++;
			final JSONObject result = toMetadataJson();
			notifyUpdate("treeUpdated", tree.getLocation());
			logger.info("Family tree '{}': metadata updated", getTreeId());
			return result;
		}
	}

	public JSONObject toMetadataJson() {
		synchronized (lock) {
			final JSONObject json = new JSONObject();
			json.put("id", getTreeId());
			json.put("name", getString(tree.name()));
			json.put("description", getString(tree.description()));
			json.put("resourcePath", tree.getLocation());
			json.put("personCount", getAll(tree.persons()).size());
			json.put("relationCount", getAll(tree.parentChildRelations()).size());
			json.put("partnershipCount", getAll(tree.partnerships()).size());
			return json;
		}
	}

	public JSONObject addPerson(JSONObject payload) {
		if (payload == null) {
			throw new IllegalArgumentException("JSON-Objekt erwartet");
		}
		final String firstName = optString(payload, "firstName");
		final String lastName = optString(payload, "lastName");
		if (firstName.isEmpty() && lastName.isEmpty()) {
			throw new IllegalArgumentException("Vorname oder Nachname muss angegeben werden");
		}
		final int gender = optInt(payload, "gender", 0);
		if (gender < 0 || gender > 3) {
			throw new IllegalArgumentException("Ungültiges Geschlecht (erlaubt: 0-3)");
		}
		final long birthDate = parseDate(payload, "birthDate");
		final long deathDate = parseDate(payload, "deathDate");
		if (birthDate > 0 && deathDate > 0 && deathDate < birthDate) {
			throw new IllegalArgumentException("Sterbedatum darf nicht vor dem Geburtsdatum liegen");
		}
		final String title = optString(payload, "title");
		final String birthName = optString(payload, "birthName");
		final String nickname = optString(payload, "nickname");
		final String imageFile = optString(payload, "imageFile");
		if (!imageFile.isEmpty()
				&& (imageStore == null || imageStore.resolve(imageFile) == null)) {
			throw new IllegalArgumentException("Bilddatei nicht gefunden: " + imageFile);
		}
		final String birthPlace = optString(payload, "birthPlace");
		final String deathPlace = optString(payload, "deathPlace");
		final String occupation = optString(payload, "occupation");
		final String notes = optString(payload, "notes");

		synchronized (lock) {
			final ResourceList<Person> persons = ensureList(tree.persons());
			if (persons.getElementType() == null) {
				persons.setElementType(Person.class);
			}
			final Person person = persons.add();
			createString(person.name(), buildDisplayName(title, firstName, lastName, birthName));
			createString(person.title(), title);
			createString(person.firstName(), firstName);
			createString(person.lastName(), lastName);
			createString(person.birthName(), birthName);
			createString(person.nickname(), nickname);
			createString(person.imageFile(), imageFile);
			createInteger(person.gender(), gender);
			createTime(person.birthDate(), birthDate);
			createTime(person.deathDate(), deathDate);
			createString(person.birthPlace(), birthPlace);
			createString(person.deathPlace(), deathPlace);
			createString(person.occupation(), occupation);
			createString(person.notes(), notes);
			person.activate(true);

			revision++;
			final JSONObject result = personToJson(person);
			notifyUpdate("personAdded", person.getLocation());
			logger.info("Family tree: person added at {}", person.getLocation());
			return result;
		}
	}

	public JSONObject updatePerson(String personId, JSONObject payload) {
		if (payload == null) {
			throw new IllegalArgumentException("JSON-Objekt erwartet");
		}
		if (personId == null || personId.trim().isEmpty()) {
			throw new IllegalArgumentException("Person-ID muss angegeben werden");
		}
		synchronized (lock) {
			final Person person = findPerson(personId);
			if (person == null) {
				throw new PersonNotFoundException("Person nicht gefunden: " + personId);
			}
			final String title = stringValue(payload, "title", getString(person.title()));
			final String firstName = stringValue(payload, "firstName", getString(person.firstName()));
			final String lastName = stringValue(payload, "lastName", getString(person.lastName()));
			if (firstName.isEmpty() && lastName.isEmpty()) {
				throw new IllegalArgumentException("Vorname oder Nachname muss angegeben werden");
			}
			final int gender = intValue(payload, "gender", getInt(person.gender()));
			if (gender < 0 || gender > 3) {
				throw new IllegalArgumentException("Ungültiges Geschlecht (erlaubt: 0-3)");
			}
			final long birthDate = dateValue(payload, "birthDate", getLong(person.birthDate()));
			final long deathDate = dateValue(payload, "deathDate", getLong(person.deathDate()));
			if (birthDate > 0 && deathDate > 0 && deathDate < birthDate) {
				throw new IllegalArgumentException("Sterbedatum darf nicht vor dem Geburtsdatum liegen");
			}
			final String birthName = stringValue(payload, "birthName", getString(person.birthName()));
			final String nickname = stringValue(payload, "nickname", getString(person.nickname()));
			final String imageFile = stringValue(payload, "imageFile", getString(person.imageFile()));
			if (!imageFile.isEmpty()
					&& (imageStore == null || imageStore.resolve(imageFile) == null)) {
				throw new IllegalArgumentException("Bilddatei nicht gefunden: " + imageFile);
			}
			final String birthPlace = stringValue(payload, "birthPlace", getString(person.birthPlace()));
			final String deathPlace = stringValue(payload, "deathPlace", getString(person.deathPlace()));
			final String occupation = stringValue(payload, "occupation", getString(person.occupation()));
			final String notes = stringValue(payload, "notes", getString(person.notes()));

			setString(person.name(), buildDisplayName(title, firstName, lastName, birthName));
			setString(person.title(), title);
			setString(person.firstName(), firstName);
			setString(person.lastName(), lastName);
			setString(person.birthName(), birthName);
			setString(person.nickname(), nickname);
			setString(person.imageFile(), imageFile);
			setInteger(person.gender(), gender);
			setTime(person.birthDate(), birthDate);
			setTime(person.deathDate(), deathDate);
			setString(person.birthPlace(), birthPlace);
			setString(person.deathPlace(), deathPlace);
			setString(person.occupation(), occupation);
			setString(person.notes(), notes);
			person.activate(true);

			revision++;
			final JSONObject result = personToJson(person);
			notifyUpdate("personUpdated", person.getLocation());
			logger.info("Family tree: person updated at {}", person.getLocation());
			return result;
		}
	}

	public JSONObject addParentChildRelation(JSONObject payload) {
		if (payload == null) {
			throw new IllegalArgumentException("JSON-Objekt erwartet");
		}
		final String parentId = optString(payload, "parent");
		final String childId = optString(payload, "child");
		if (parentId.isEmpty()) {
			throw new IllegalArgumentException("Elternteil muss angegeben werden");
		}
		if (childId.isEmpty()) {
			throw new IllegalArgumentException("Kind muss angegeben werden");
		}
		if (parentId.equals(childId)) {
			throw new IllegalArgumentException("Elternteil und Kind müssen verschieden sein");
		}
		final int relationType = optInt(payload, "relationType", 0);
		if (relationType < 0 || relationType > 3) {
			throw new IllegalArgumentException("Ungültiger Beziehungstyp (erlaubt: 0-3)");
		}
		final long startDate = parseDate(payload, "startDate");
		final String notes = optString(payload, "notes");

		synchronized (lock) {
			final ResourceList<ParentChildRelation> relations = ensureList(tree.parentChildRelations());
			if (relations.getElementType() == null) {
				relations.setElementType(ParentChildRelation.class);
			}
			final Person parent = findPerson(parentId);
			if (parent == null) {
				throw new IllegalArgumentException("Elternteil nicht gefunden: " + parentId);
			}
			final Person child = findPerson(childId);
			if (child == null) {
				throw new IllegalArgumentException("Kind nicht gefunden: " + childId);
			}
			for (ParentChildRelation existing : relations.getAllElements()) {
				if (parentId.equals(refId(existing.parent())) && childId.equals(refId(existing.child()))) {
					throw new IllegalArgumentException("Diese Eltern-Kind-Beziehung existiert bereits");
				}
			}
			final ParentChildRelation relation = relations.add();
			relation.parent().setAsReference(parent);
			relation.child().setAsReference(child);
			createInteger(relation.relationType(), relationType);
			createTime(relation.startDate(), startDate);
			createString(relation.notes(), notes);
			relation.activate(true);

			revision++;
			final JSONObject result = relationToJson(relation);
			notifyUpdate("parentChildRelationAdded", relation.getLocation());
			logger.info("Family tree: parent-child relation added at {}", relation.getLocation());
			return result;
		}
	}

	public JSONObject addPartnership(JSONObject payload) {
		if (payload == null) {
			throw new IllegalArgumentException("JSON-Objekt erwartet");
		}
		final String partner1Id = optString(payload, "partner1");
		final String partner2Id = optString(payload, "partner2");
		if (partner1Id.isEmpty()) {
			throw new IllegalArgumentException("Partner 1 muss angegeben werden");
		}
		if (partner2Id.isEmpty()) {
			throw new IllegalArgumentException("Partner 2 muss angegeben werden");
		}
		if (partner1Id.equals(partner2Id)) {
			throw new IllegalArgumentException("Die Partner müssen verschieden sein");
		}
		final int status = optInt(payload, "status", 0);
		if (status < 0 || status > 4) {
			throw new IllegalArgumentException("Ungültiger Partnerschaftsstatus (erlaubt: 0-4)");
		}
		final long startDate = parseDate(payload, "startDate");
		final long endDate = parseDate(payload, "endDate");
		if (startDate > 0 && endDate > 0 && endDate < startDate) {
			throw new IllegalArgumentException("Enddatum darf nicht vor dem Startdatum liegen");
		}
		final String place = optString(payload, "place");
		final String notes = optString(payload, "notes");

		synchronized (lock) {
			final ResourceList<Partnership> partnerships = ensureList(tree.partnerships());
			if (partnerships.getElementType() == null) {
				partnerships.setElementType(Partnership.class);
			}
			final Person partner1 = findPerson(partner1Id);
			if (partner1 == null) {
				throw new IllegalArgumentException("Partner 1 nicht gefunden: " + partner1Id);
			}
			final Person partner2 = findPerson(partner2Id);
			if (partner2 == null) {
				throw new IllegalArgumentException("Partner 2 nicht gefunden: " + partner2Id);
			}
			for (Partnership existing : partnerships.getAllElements()) {
				final String a = refId(existing.partner1());
				final String b = refId(existing.partner2());
				if ((partner1Id.equals(a) && partner2Id.equals(b))
						|| (partner1Id.equals(b) && partner2Id.equals(a))) {
					throw new IllegalArgumentException("Diese Partnerschaft existiert bereits");
				}
			}
			final Partnership partnership = partnerships.add();
			partnership.partner1().setAsReference(partner1);
			partnership.partner2().setAsReference(partner2);
			createInteger(partnership.status(), status);
			createTime(partnership.startDate(), startDate);
			createTime(partnership.endDate(), endDate);
			createString(partnership.place(), place);
			createString(partnership.notes(), notes);
			partnership.activate(true);

			revision++;
			final JSONObject result = partnershipToJson(partnership);
			notifyUpdate("partnershipAdded", partnership.getLocation());
			logger.info("Family tree: partnership added at {}", partnership.getLocation());
			return result;
		}
	}

	public JSONObject toJson() {
		synchronized (lock) {
			final JSONObject result = new JSONObject();
			result.put("id", getTreeId());
			result.put("name", getString(tree.name()));
			result.put("description", getString(tree.description()));
			final String rootId = refId(tree.rootPerson());
			result.put("rootPerson", rootId != null ? rootId : JSONObject.NULL);

			final JSONArray persons = new JSONArray();
			for (Person person : getAll(tree.persons())) {
				persons.put(personToJson(person));
			}
			result.put("persons", persons);

			final JSONArray relations = new JSONArray();
			for (ParentChildRelation relation : getAll(tree.parentChildRelations())) {
				relations.put(relationToJson(relation));
			}
			result.put("parentChildRelations", relations);

			final JSONArray partnerships = new JSONArray();
			for (Partnership partnership : getAll(tree.partnerships())) {
				partnerships.put(partnershipToJson(partnership));
			}
			result.put("partnerships", partnerships);
			return result;
		}
	}

	public String buildMessage(String event, String entityId) {
		synchronized (lock) {
			final JSONObject message = new JSONObject();
			message.put("type", "initial".equals(event) ? "snapshot" : "update");
			message.put("event", event);
			message.put("treeId", getTreeId());
			message.put("revision", revision);
			if (entityId != null) {
				message.put("entityId", entityId);
			}
			message.put("tree", toJson());
			return message.toString();
		}
	}

	private void notifyUpdate(String event, String entityId) {
		final TreeUpdateListener listener = updateListener;
		if (listener == null) {
			return;
		}
		final String message = buildMessage(event, entityId);
		listener.onTreeChanged(event, entityId, message);
	}

	private Person findPerson(String id) {
		for (Person person : getAll(tree.persons())) {
			if (id.equals(person.getLocation())) {
				return person;
			}
		}
		return null;
	}

	private JSONObject personToJson(Person person) {
		final JSONObject json = new JSONObject();
		json.put("id", person.getLocation());
		json.put("name", getString(person.name()));
		json.put("title", getString(person.title()));
		json.put("firstName", getString(person.firstName()));
		json.put("lastName", getString(person.lastName()));
		json.put("birthName", getString(person.birthName()));
		json.put("nickname", getString(person.nickname()));
		json.put("imageFile", getString(person.imageFile()));
		json.put("gender", getInt(person.gender()));
		json.put("birthDate", getLong(person.birthDate()));
		json.put("deathDate", getLong(person.deathDate()));
		json.put("birthPlace", getString(person.birthPlace()));
		json.put("deathPlace", getString(person.deathPlace()));
		json.put("occupation", getString(person.occupation()));
		json.put("notes", getString(person.notes()));
		return json;
	}

	private JSONObject relationToJson(ParentChildRelation relation) {
		final JSONObject json = new JSONObject();
		json.put("id", relation.getLocation());
		final String parentId = refId(relation.parent());
		json.put("parent", parentId != null ? parentId : JSONObject.NULL);
		final String childId = refId(relation.child());
		json.put("child", childId != null ? childId : JSONObject.NULL);
		json.put("relationType", getInt(relation.relationType()));
		json.put("startDate", getLong(relation.startDate()));
		json.put("notes", getString(relation.notes()));
		return json;
	}

	private JSONObject partnershipToJson(Partnership partnership) {
		final JSONObject json = new JSONObject();
		json.put("id", partnership.getLocation());
		final String partner1Id = refId(partnership.partner1());
		json.put("partner1", partner1Id != null ? partner1Id : JSONObject.NULL);
		final String partner2Id = refId(partnership.partner2());
		json.put("partner2", partner2Id != null ? partner2Id : JSONObject.NULL);
		json.put("status", getInt(partnership.status()));
		json.put("startDate", getLong(partnership.startDate()));
		json.put("endDate", getLong(partnership.endDate()));
		json.put("place", getString(partnership.place()));
		json.put("notes", getString(partnership.notes()));
		return json;
	}

	private static String buildDisplayName(String title, String firstName, String lastName, String birthName) {
		final StringBuilder builder = new StringBuilder();
		appendNamePart(builder, title);
		appendNamePart(builder, firstName);
		appendNamePart(builder, lastName);
		final String name = builder.toString().trim();
		if (!name.isEmpty()) {
			return name;
		}
		if (birthName != null && !birthName.isEmpty()) {
			return birthName;
		}
		return "Unbenannt";
	}

	private static void appendNamePart(StringBuilder builder, String part) {
		if (part == null) {
			return;
		}
		final String trimmed = part.trim();
		if (trimmed.isEmpty()) {
			return;
		}
		if (builder.length() > 0) {
			builder.append(' ');
		}
		builder.append(trimmed);
	}

	private static <T extends Resource> ResourceList<T> ensureList(ResourceList<T> list) {
		if (!list.exists()) {
			list.create();
		}
		if (!list.isActive()) {
			list.activate(false);
		}
		return list;
	}

	private static <T extends Resource> List<T> getAll(ResourceList<T> list) {
		if (list == null || !list.exists()) {
			return Collections.emptyList();
		}
		return list.getAllElements();
	}

	private static void createString(StringResource resource, String value) {
		final StringResource created = resource.create();
		created.setValue(value != null ? value : "");
	}

	private static void setString(StringResource resource, String value) {
		final StringResource target = resource.exists() ? resource : (StringResource) resource.create();
		target.setValue(value != null ? value : "");
		if (!target.isActive()) {
			target.activate(false);
		}
	}

	private static void createInteger(IntegerResource resource, int value) {
		final IntegerResource created = resource.create();
		created.setValue(value);
	}

	private static void setInteger(IntegerResource resource, int value) {
		final IntegerResource target = resource.exists() ? resource : (IntegerResource) resource.create();
		target.setValue(value);
		if (!target.isActive()) {
			target.activate(false);
		}
	}

	private static void createTime(TimeResource resource, long value) {
		final TimeResource created = resource.create();
		created.setValue(value);
	}

	private static void setTime(TimeResource resource, long value) {
		final TimeResource target = resource.exists() ? resource : (TimeResource) resource.create();
		target.setValue(value);
		if (!target.isActive()) {
			target.activate(false);
		}
	}

	private static String getString(StringResource resource) {
		if (resource == null || !resource.exists()) {
			return "";
		}
		final String value = resource.getValue();
		return value != null ? value : "";
	}

	private static int getInt(IntegerResource resource) {
		if (resource == null || !resource.exists()) {
			return 0;
		}
		return resource.getValue();
	}

	private static long getLong(TimeResource resource) {
		if (resource == null || !resource.exists()) {
			return 0L;
		}
		return resource.getValue();
	}

	private static String refId(Resource reference) {
		if (reference == null || !reference.exists()) {
			return null;
		}
		return reference.getLocation();
	}

	private static String stringValue(JSONObject payload, String key, String existing) {
		return payload.has(key) ? optString(payload, key) : existing;
	}

	private static int intValue(JSONObject payload, String key, int existing) {
		return payload.has(key) ? optInt(payload, key, existing) : existing;
	}

	private static long dateValue(JSONObject payload, String key, long existing) {
		return payload.has(key) ? parseDate(payload, key) : existing;
	}

	private static String optString(JSONObject payload, String key) {
		if (!payload.has(key) || payload.isNull(key)) {
			return "";
		}
		final Object raw = payload.opt(key);
		if (raw == null || raw == JSONObject.NULL) {
			return "";
		}
		return String.valueOf(raw).trim();
	}

	private static int optInt(JSONObject payload, String key, int defaultValue) {
		if (!payload.has(key) || payload.isNull(key)) {
			return defaultValue;
		}
		final Object raw = payload.opt(key);
		if (raw instanceof Number) {
			return ((Number) raw).intValue();
		}
		final String value = String.valueOf(raw).trim();
		if (value.isEmpty()) {
			return defaultValue;
		}
		try {
			return Integer.parseInt(value);
		} catch (NumberFormatException e) {
			throw new IllegalArgumentException("Ungültiger Wert für '" + key + "': " + value);
		}
	}

	private static long parseDate(JSONObject payload, String key) {
		if (!payload.has(key) || payload.isNull(key)) {
			return 0L;
		}
		final Object raw = payload.opt(key);
		if (raw == null || raw == JSONObject.NULL) {
			return 0L;
		}
		if (raw instanceof Number) {
			return ((Number) raw).longValue();
		}
		final String value = String.valueOf(raw).trim();
		if (value.isEmpty()) {
			return 0L;
		}
		if (value.matches("\\d+")) {
			return Long.parseLong(value);
		}
		final String datePart = value.length() > 10 ? value.substring(0, 10) : value;
		final SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd");
		format.setLenient(false);
		format.setTimeZone(TimeZone.getTimeZone("UTC"));
		try {
			final Date date = format.parse(datePart);
			return date.getTime();
		} catch (ParseException e) {
			throw new IllegalArgumentException("Ungültiges Datum für '" + key + "': " + value
					+ " (erwartet yyyy-MM-dd)");
		}
	}
}
