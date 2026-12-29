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
package org.ogema.model.familytree;

import org.ogema.core.model.Resource;
import org.ogema.core.model.simple.IntegerResource;
import org.ogema.core.model.simple.StringResource;
import org.ogema.core.model.simple.TimeResource;

/**
 * Relation between a parent and a child.
 * <p>
 * {@link #parent()} and {@link #child()} are intended to be set as references
 * to {@link Person} resources of the same {@link FamilyTree}.
 */
public interface ParentChildRelation extends Resource {

	/**
	 * Reference to the parent person.
	 */
	Person parent();

	/**
	 * Reference to the child person.
	 */
	Person child();

	/**
	 * Type of parent-child relation<br>
	 * 0: unknown / other<br>
	 * 1: biological<br>
	 * 2: adoptive<br>
	 * 3: foster / step
	 */
	IntegerResource relationType();

	/**
	 * Start of the relation, for example an adoption date, in ms since epoch.
	 * 0 means unknown / not applicable.
	 */
	TimeResource startDate();

	/**
	 * Free-text notes about the relation.
	 */
	StringResource notes();
}
