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
 * Partnership or marriage between two persons.
 * <p>
 * {@link #partner1()} and {@link #partner2()} are intended to be set as
 * references to {@link Person} resources of the same {@link FamilyTree}.
 */
public interface Partnership extends Resource {

	/**
	 * Reference to the first partner.
	 */
	Person partner1();

	/**
	 * Reference to the second partner.
	 */
	Person partner2();

	/**
	 * Status of the partnership<br>
	 * 0: unknown<br>
	 * 1: married<br>
	 * 2: unmarried partnership<br>
	 * 3: divorced / separated<br>
	 * 4: widowed
	 */
	IntegerResource status();

	/**
	 * Start of the partnership or marriage date in ms since epoch.
	 * 0 means unknown.
	 */
	TimeResource startDate();

	/**
	 * End of the partnership or marriage date in ms since epoch.
	 * 0 means unknown / still ongoing.
	 */
	TimeResource endDate();

	/**
	 * Place of the partnership / marriage.
	 */
	StringResource place();

	/**
	 * Free-text notes about the partnership.
	 */
	StringResource notes();
}
